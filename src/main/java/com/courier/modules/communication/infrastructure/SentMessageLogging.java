package com.courier.modules.communication.infrastructure;

import com.courier.modules.communication.application.SentMessageRecorder;
import com.courier.modules.communication.application.provider.EmailProvider;
import com.courier.modules.communication.application.provider.ProviderSendResult;
import com.courier.modules.communication.application.provider.SmsProvider;
import com.courier.modules.communication.application.provider.WhatsAppProvider;
import com.courier.modules.communication.domain.CommunicationChannel;
import com.courier.modules.communication.domain.SentMessageRepository;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Wraps every {@link EmailProvider}, {@link SmsProvider} and {@link WhatsAppProvider} bean so each {@code send}
 * is recorded in {@code sent_messages} (V268), whichever part of the system called it. Template submission,
 * status and pricing calls pass straight through.
 */
@Configuration
public class SentMessageLogging {

    @Bean
    SentMessageRecorder sentMessageRecorder(SentMessageRepository repository, PlatformTransactionManager txManager) {
        return new SentMessageRecorder(repository, txManager);
    }

    @Bean
    static BeanPostProcessor sentMessageLoggingPostProcessor(ObjectProvider<SentMessageRecorder> recorder) {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                // Test doubles stay as they are, so a test can still stub and verify them.
                if (bean.getClass().getName().contains("$MockitoMock$")) return bean;
                String provider = AopUtils.getTargetClass(bean).getSimpleName();
                if (bean instanceof EmailProvider e && !(bean instanceof LoggedEmail)) return new LoggedEmail(e, provider, recorder);
                if (bean instanceof SmsProvider s && !(bean instanceof LoggedSms)) return new LoggedSms(s, provider, recorder);
                if (bean instanceof WhatsAppProvider w && !(bean instanceof LoggedWhatsApp)) return new LoggedWhatsApp(w, provider, recorder);
                return bean;
            }
        };
    }

    /** Calls the provider and records the outcome; the provider's own exception still reaches the caller. */
    static ProviderSendResult sendAndRecord(ObjectProvider<SentMessageRecorder> recorder, CommunicationChannel channel,
                                            String to, List<String> cc, String subject, String content, String provider,
                                            Supplier<ProviderSendResult> send) {
        ProviderSendResult result;
        try {
            result = send.get();
        } catch (RuntimeException e) {
            String why = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            recorder.ifAvailable(r -> r.record(channel, to, cc, subject, content, provider, null, why));
            throw e;
        }
        recorder.ifAvailable(r -> r.record(channel, to, cc, subject, content, provider,
                result == null ? null : result.providerMessageId(), null));
        return result;
    }

    record LoggedEmail(EmailProvider delegate, String provider, ObjectProvider<SentMessageRecorder> recorder)
            implements EmailProvider {
        @Override
        public ProviderSendResult send(EmailMessage m, EmailIdentity identity) {
            return sendAndRecord(recorder, CommunicationChannel.EMAIL, m.toEmail(), m.cc(), m.subject(), m.htmlBody(),
                    provider, () -> delegate.send(m, identity));
        }
    }

    record LoggedSms(SmsProvider delegate, String provider, ObjectProvider<SentMessageRecorder> recorder)
            implements SmsProvider {
        @Override
        public ProviderSendResult send(SmsMessage m, SmsCredentials credentials) {
            return sendAndRecord(recorder, CommunicationChannel.SMS, m.toE164(), List.of(), null, m.body(),
                    provider, () -> delegate.send(m, credentials));
        }
    }

    record LoggedWhatsApp(WhatsAppProvider delegate, String provider, ObjectProvider<SentMessageRecorder> recorder)
            implements WhatsAppProvider {
        @Override
        public ProviderSendResult send(WhatsAppMessage m, WhatsAppCredentials credentials) {
            return sendAndRecord(recorder, CommunicationChannel.WHATSAPP, m.toE164(), List.of(),
                    m.approvedTemplateName(), values(m), provider, () -> delegate.send(m, credentials));
        }

        @Override
        public TemplateSubmissionResult submitTemplate(TemplateSubmission s, WhatsAppCredentials c) {
            return delegate.submitTemplate(s, c);
        }

        @Override
        public TemplateStatusResult fetchTemplateStatus(String name, String language, WhatsAppCredentials c) {
            return delegate.fetchTemplateStatus(name, language, c);
        }

        @Override
        public PricingReport fetchPricing(WhatsAppCredentials c, Instant from, Instant to) {
            return delegate.fetchPricing(c, from, to);
        }

        /** The template's values, one per line: header, body {{1}}..{{n}}, then URL buttons. */
        private static String values(WhatsAppMessage m) {
            List<String> lines = new ArrayList<>();
            if (m.headerParameter() != null) lines.add("Header: " + m.headerParameter());
            List<String> params = m.templateParameters() == null ? List.of() : m.templateParameters();
            for (int i = 0; i < params.size(); i++) lines.add("{{" + (i + 1) + "}} " + params.get(i));
            if (m.buttonParameters() != null) {
                m.buttonParameters().forEach(b -> lines.add("Button " + (b.index() + 1) + ": " + b.text()));
            }
            return String.join("\n", lines);
        }
    }
}
