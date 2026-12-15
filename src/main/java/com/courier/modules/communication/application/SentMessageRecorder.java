package com.courier.modules.communication.application;

import com.courier.modules.communication.application.provider.SentMessageContent;
import com.courier.modules.communication.domain.CommunicationChannel;
import com.courier.modules.communication.domain.SentMessage;
import com.courier.modules.communication.domain.SentMessageRepository;
import com.courier.shared.company.CompanyContext;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.util.List;

/**
 * Writes one {@link SentMessage} row per message handed to a provider. Runs in its own transaction, so a send is
 * recorded even when the caller's transaction rolls back, and never throws: a failure to record must not stop or
 * fail the send itself.
 */
@Slf4j
public class SentMessageRecorder {

    static final int MAX_CONTENT = 200_000;

    private final SentMessageRepository repository;
    private final TransactionTemplate tx;

    public SentMessageRecorder(SentMessageRepository repository, PlatformTransactionManager txManager) {
        this.repository = repository;
        this.tx = new TransactionTemplate(txManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** @param error null when the provider accepted the message */
    public void record(CommunicationChannel channel, String recipient, List<String> cc, String subject, String content,
                       String provider, String providerMessageId, String error) {
        try {
            boolean hidden = SentMessageContent.isHidden();
            SentMessage row = new SentMessage();
            row.setCompanyId(CompanyContext.getCompanyId().orElse(null));
            row.setChannel(channel);
            row.setRecipient(cut(recipient == null ? "" : recipient, 320));
            row.setCc(cc == null || cc.isEmpty() ? null : cut(String.join(", ", cc), 1000));
            row.setSubject(hidden ? null : cut(subject, 500));
            row.setContent(hidden ? null : cut(content, MAX_CONTENT));
            row.setContentHidden(hidden);
            row.setStatus(error == null ? SentMessage.Status.SENT : SentMessage.Status.FAILED);
            row.setError(cut(error, 1000));
            row.setProvider(cut(provider, 60));
            row.setProviderMessageId(cut(providerMessageId, 255));
            row.setSentAt(Instant.now());
            tx.executeWithoutResult(s -> repository.save(row));
        } catch (RuntimeException e) {
            log.warn("Could not record a sent {} message: {}", channel, e.toString());
        }
    }

    static String cut(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
