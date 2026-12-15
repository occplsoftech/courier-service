package com.courier.modules.communication.application;

import com.courier.modules.communication.domain.CommunicationChannel;
import com.courier.modules.communication.domain.SentMessage;
import com.courier.modules.communication.domain.SentMessageRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Reads the sent-message log (V268). A company admin sees their own company's messages; a super admin with no
 * company selected sees every company's and the platform's own e-mails, optionally narrowed to one company.
 */
@Service
@RequiredArgsConstructor
public class SentMessageService {

    /** A company admin, the super admin, or anyone given SENT_MESSAGE_READ (Assign Permissions / User Permissions). */
    static final String READERS = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '" + Roles.SUPER_ADMIN + "')"
            + " or hasAuthority('SENT_MESSAGE_READ')";

    private final SentMessageRepository repository;

    /** @param q part of the recipient, subject or text (case ignored) */
    public record Search(CommunicationChannel channel, SentMessage.Status status, String q, Instant from, Instant to,
                         UUID companyId) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public Page<SentMessage> search(Search search, Pageable pageable) {
        UUID scope = scope(search == null ? null : search.companyId());
        Search s = search == null ? new Search(null, null, null, null, null, null) : search;
        Specification<SentMessage> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (scope != null) p.add(cb.equal(root.get("companyId"), scope));
            if (s.channel() != null) p.add(cb.equal(root.get("channel"), s.channel()));
            if (s.status() != null) p.add(cb.equal(root.get("status"), s.status()));
            if (s.from() != null) p.add(cb.greaterThanOrEqualTo(root.get("sentAt"), s.from()));
            if (s.to() != null) p.add(cb.lessThan(root.get("sentAt"), s.to()));
            if (s.q() != null && !s.q().isBlank()) {
                String like = "%" + s.q().trim().toLowerCase(Locale.ROOT).replace("%", "\\%").replace("_", "\\_") + "%";
                p.add(cb.or(cb.like(cb.lower(root.get("recipient")), like),
                        cb.like(cb.lower(root.get("subject")), like)));
            }
            return cb.and(p.toArray(Predicate[]::new));
        };
        return repository.findAll(spec, pageable);
    }

    @Transactional(readOnly = true)
    @PreAuthorize(READERS)
    public SentMessage get(UUID id) {
        UUID scope = scope(null);
        return repository.findById(id)
                .filter(m -> scope == null || scope.equals(m.getCompanyId()))
                .orElseThrow(() -> new ResourceNotFoundException("SentMessage", id));
    }

    /**
     * The company to filter by; null = every company. A super admin sees every company (their own token carries the
     * platform's placeholder company, which owns no messages) unless they ask for one; anyone else sees their own.
     */
    private static UUID scope(UUID requested) {
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isSuperAdmin()) return requested;
        return CompanyContext.getCompanyId().orElseThrow(() -> new AccessDeniedException("No company selected."));
    }
}
