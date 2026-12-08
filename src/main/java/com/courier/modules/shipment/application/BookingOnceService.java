package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.BookingRequest;
import com.courier.modules.shipment.domain.BookingRequestRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Books a shipment once however often the request arrives (V238). On a weak signal the app can lose the reply of a
 * booking that was saved; it sends the booking again with the same {@code Idempotency-Key} and gets that shipment.
 */
@Service
@RequiredArgsConstructor
public class BookingOnceService {

    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{16,80}");

    private final BookingRequestRepository requests;
    private final ShipmentService shipmentService;
    private final PlatformTransactionManager transactionManager;

    /**
     * @param key     the caller's request key; null books without this protection
     * @param request the booking as sent, to tell a repeat from another booking under the same key
     * @param booking makes the shipment; runs in the transaction that stores the key, so both are saved or neither
     */
    public Shipment book(String key, String request, Supplier<Shipment> booking) {
        if (key == null) {
            return booking.get();
        }
        if (!KEY.matcher(key).matches()) {
            throw new BusinessRuleException("The Idempotency-Key header must be 16-80 letters, digits, - or _.");
        }
        UUID companyId = CompanyContext.requireCompanyId();
        UUID userId = SecurityUtils.requireCurrentUser().userId();
        String hash = sha256(request);

        Optional<BookingRequest> earlier = requests.findByCompanyIdAndUserIdAndIdempotencyKey(companyId, userId, key);
        if (earlier.isPresent()) {
            return shipmentOf(earlier.get(), hash);
        }
        try {
            return new TransactionTemplate(transactionManager).execute(tx -> {
                // First, and flushed: a second request with this key waits here until the first one has committed.
                BookingRequest row = requests.saveAndFlush(BookingRequest.builder()
                        .userId(userId).idempotencyKey(key).requestHash(hash).build());
                Shipment shipment = booking.get();
                row.setShipmentId(shipment.getId());
                requests.save(row);
                return shipment;
            });
        } catch (DataIntegrityViolationException raced) {
            return shipmentOf(requests.findByCompanyIdAndUserIdAndIdempotencyKey(companyId, userId, key)
                    .orElseThrow(() -> raced), hash);
        }
    }

    private Shipment shipmentOf(BookingRequest earlier, String hash) {
        if (!earlier.getRequestHash().equals(hash)) {
            throw new BusinessRuleException(ErrorCode.IDEMPOTENCY_KEY_REUSED, ErrorCode.IDEMPOTENCY_KEY_REUSED.getDefaultMessage());
        }
        return shipmentService.getById(earlier.getShipmentId());
    }

    private static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
