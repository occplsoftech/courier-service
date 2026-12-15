package com.courier.modules.communication.api;

import com.courier.modules.communication.application.SentMessageService;
import com.courier.modules.communication.domain.CommunicationChannel;
import com.courier.modules.communication.domain.SentMessage;
import com.courier.shared.api.ApiResponse;
import com.courier.shared.api.PageResponse;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/communication/sent-messages")
@RequiredArgsConstructor
@SecurityRequirement(name = "bearerAuth")
@Tag(name = "Sent Messages", description = "Every e-mail, WhatsApp and SMS sent, from any part of the system")
public class SentMessageController {

    private static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

    private final SentMessageService service;

    /** One row of the list: no message text (open a row for that). */
    public record Row(UUID id, UUID companyId, CommunicationChannel channel, String recipient, String cc, String subject,
                      boolean contentHidden, SentMessage.Status status, String error, String provider, boolean logOnly,
                      Instant sentAt) {
        static Row of(SentMessage m) {
            return new Row(m.getId(), m.getCompanyId(), m.getChannel(), m.getRecipient(), m.getCc(), m.getSubject(),
                    m.isContentHidden(), m.getStatus(), m.getError(), m.getProvider(), m.isLogOnly(), m.getSentAt());
        }
    }

    public record Detail(Row row, String content, String providerMessageId) {
    }

    @GetMapping
    @Operation(summary = "Search sent messages", description = "Company admin: their company. Super admin with no "
            + "company selected: every company and the platform's own e-mails; companyId narrows it. "
            + "`from`/`to` are dates (India time), both included; `q` matches the recipient or subject.")
    public ApiResponse<PageResponse<Row>> list(
            @RequestParam(required = false) CommunicationChannel channel,
            @RequestParam(required = false) SentMessage.Status status,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) UUID companyId,
            @PageableDefault(size = 25, sort = "sentAt", direction = Sort.Direction.DESC) Pageable pageable) {
        var search = new SentMessageService.Search(channel, status, q,
                from == null ? null : from.atStartOfDay(INDIA).toInstant(),
                to == null ? null : to.plusDays(1).atStartOfDay(INDIA).toInstant(), companyId);
        return ApiResponse.success(PageResponse.from(service.search(search, pageable).map(Row::of)));
    }

    @GetMapping("/{id}")
    @Operation(summary = "One sent message, with its text", description = "The text is null for one-time codes and "
            + "sign-in e-mails (contentHidden).")
    public ApiResponse<Detail> get(@PathVariable UUID id) {
        SentMessage m = service.get(id);
        return ApiResponse.success(new Detail(Row.of(m), m.getContent(), m.getProviderMessageId()));
    }
}
