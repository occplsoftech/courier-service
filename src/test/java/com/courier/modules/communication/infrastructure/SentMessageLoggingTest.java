package com.courier.modules.communication.infrastructure;

import com.courier.modules.communication.application.SentMessageRecorder;
import com.courier.modules.communication.application.provider.EmailProvider;
import com.courier.modules.communication.application.provider.ProviderSendException;
import com.courier.modules.communication.application.provider.ProviderSendResult;
import com.courier.modules.communication.application.provider.SentMessageContent;
import com.courier.modules.communication.application.provider.SmsProvider;
import com.courier.modules.communication.application.provider.WhatsAppProvider;
import com.courier.modules.communication.domain.CommunicationChannel;
import com.courier.modules.communication.domain.SentMessage;
import com.courier.modules.communication.domain.SentMessageRepository;
import com.courier.shared.company.CompanyContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SentMessageLoggingTest {

    /** Runs the recorder's transaction callback inline. */
    static class NoTx extends AbstractPlatformTransactionManager {
        @Override protected Object doGetTransaction() { return new Object(); }
        @Override protected void doBegin(Object t, org.springframework.transaction.TransactionDefinition d) { }
        @Override protected void doCommit(DefaultTransactionStatus s) { }
        @Override protected void doRollback(DefaultTransactionStatus s) { }
    }

    private final SentMessageRepository repository = mock(SentMessageRepository.class);
    private final BeanPostProcessor processor;

    SentMessageLoggingTest() {
        DefaultListableBeanFactory factory = new DefaultListableBeanFactory();
        factory.registerSingleton("recorder", new SentMessageRecorder(repository, new NoTx()));
        ObjectProvider<SentMessageRecorder> recorder = factory.getBeanProvider(SentMessageRecorder.class);
        processor = SentMessageLogging.sentMessageLoggingPostProcessor(recorder);
    }

    @AfterEach
    void clear() {
        CompanyContext.clear();
    }

    private SentMessage saved() {
        ArgumentCaptor<SentMessage> row = ArgumentCaptor.forClass(SentMessage.class);
        verify(repository).save(row.capture());
        return row.getValue();
    }

    static class FakeSms implements SmsProvider {
        boolean fail;
        @Override public ProviderSendResult send(SmsMessage m, SmsCredentials c) {
            if (fail) throw new ProviderSendException("gateway said no");
            return new ProviderSendResult("sms-1");
        }
    }

    @Test
    void recordsAnSentSmsWithItsCompanyTextAndProvider() {
        UUID company = UUID.randomUUID();
        CompanyContext.setCompanyId(company);
        SmsProvider sms = (SmsProvider) processor.postProcessAfterInitialization(new FakeSms(), "sms");

        assertThat(sms.send(new SmsProvider.SmsMessage("+919800000001", "Your parcel is out for delivery"), null)
                .providerMessageId()).isEqualTo("sms-1");

        SentMessage row = saved();
        assertThat(row.getCompanyId()).isEqualTo(company);
        assertThat(row.getChannel()).isEqualTo(CommunicationChannel.SMS);
        assertThat(row.getRecipient()).isEqualTo("+919800000001");
        assertThat(row.getContent()).isEqualTo("Your parcel is out for delivery");
        assertThat(row.getStatus()).isEqualTo(SentMessage.Status.SENT);
        assertThat(row.getProvider()).isEqualTo("FakeSms");
        assertThat(row.getProviderMessageId()).isEqualTo("sms-1");
    }

    @Test
    void recordsAFailedSendAndStillThrows() {
        FakeSms fake = new FakeSms();
        fake.fail = true;
        SmsProvider sms = (SmsProvider) processor.postProcessAfterInitialization(fake, "sms");

        assertThatThrownBy(() -> sms.send(new SmsProvider.SmsMessage("+919800000001", "hi"), null))
                .isInstanceOf(ProviderSendException.class);
        SentMessage row = saved();
        assertThat(row.getStatus()).isEqualTo(SentMessage.Status.FAILED);
        assertThat(row.getError()).isEqualTo("gateway said no");
        assertThat(row.getCompanyId()).isNull();
    }

    @Test
    void hidesTheSubjectAndTextOfOneTimeCodes() {
        EmailProvider email = (EmailProvider) processor.postProcessAfterInitialization(
                (EmailProvider) (m, id) -> new ProviderSendResult("e-1"), "email");

        SentMessageContent.hidden(() -> email.send(new EmailProvider.EmailMessage("a@b.test",
                "Your KYC verification code: 123456", "<p>123456</p>"), null));

        SentMessage row = saved();
        assertThat(row.isContentHidden()).isTrue();
        assertThat(row.getSubject()).isNull();
        assertThat(row.getContent()).isNull();
        assertThat(row.getRecipient()).isEqualTo("a@b.test");
        assertThat(SentMessageContent.isHidden()).isFalse();
    }

    @Test
    void recordsWhatsAppTemplateAndValuesButPassesTemplateCallsThrough() {
        WhatsAppProvider real = mock(WhatsAppProvider.class, org.mockito.Mockito.withSettings().name("real"));
        when(real.send(any(), any())).thenReturn(new ProviderSendResult("wamid.1"));
        // A Mockito mock is left unwrapped (tests stub and verify it), so wrap the plain delegate directly.
        WhatsAppProvider wa = new SentMessageLogging.LoggedWhatsApp(real, "MetaWhatsAppProvider",
                new DefaultListableBeanFactory() {{
                    registerSingleton("r", new SentMessageRecorder(repository, new NoTx()));
                }}.getBeanProvider(SentMessageRecorder.class));

        wa.send(new WhatsAppProvider.WhatsAppMessage("+919800000001", "shipment_booked", List.of("AWB1", "Pune")), null);
        wa.fetchTemplateStatus("shipment_booked", "en", null);

        SentMessage row = saved();
        assertThat(row.getChannel()).isEqualTo(CommunicationChannel.WHATSAPP);
        assertThat(row.getSubject()).isEqualTo("shipment_booked");
        assertThat(row.getContent()).isEqualTo("{{1}} AWB1\n{{2}} Pune");
        verify(real).fetchTemplateStatus("shipment_booked", "en", null);
    }

    @Test
    void leavesMockitoMocksUnwrapped() {
        SmsProvider mockSms = mock(SmsProvider.class);
        assertThat(processor.postProcessAfterInitialization(mockSms, "sms")).isSameAs(mockSms);
    }
}
