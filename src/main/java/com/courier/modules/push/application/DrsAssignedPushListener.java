package com.courier.modules.push.application;

import com.courier.modules.push.domain.PushMessage;
import com.courier.modules.push.domain.PushSender;
import com.courier.modules.shipment.application.event.DrsAssigned;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.List;
import java.util.Map;

/**
 * "New DRS assigned" on the delivery boy's phone(s) once the DRS is committed (QA IS019). Off the request thread; a
 * failure is logged and swallowed — a missed push never undoes a DRS. Tokens FCM reports dead are forgotten.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DrsAssignedPushListener {

    public static final String TYPE = "DRS_ASSIGNED";

    private final PushSender sender;
    private final DeviceTokenService tokens;

    @Async("pushExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(DrsAssigned event) {
        try {
            send(event);
        } catch (Exception e) {
            log.error("DRS {}: push to delivery user {} failed", event.drsNumber(), event.deliveryUserId(), e);
        }
    }

    void send(DrsAssigned event) {
        if (!sender.enabled() || event.deliveryUserId() == null || event.shipmentCount() <= 0) {
            return;
        }
        if (event.deliveryUserId().equals(event.assignedBy())) {
            return; // his own "Make my DRS"
        }
        List<String> targets = tokens.tokensOf(event.companyId(), event.deliveryUserId());
        if (targets.isEmpty()) {
            return;
        }
        PushMessage message = message(event);
        for (String token : targets) {
            PushSender.Result result = sender.send(token, message);
            if (result == PushSender.Result.INVALID_TOKEN) {
                tokens.forget(token);
            }
        }
    }

    static PushMessage message(DrsAssigned event) {
        int n = event.shipmentCount();
        String drs = event.drsNumber() == null ? "" : event.drsNumber();
        String body = (drs.isBlank() ? "" : drs + " · ") + n + (n == 1 ? " shipment" : " shipments");
        return new PushMessage("New DRS assigned", body, Map.of("type", TYPE, "drsNumber", drs));
    }
}
