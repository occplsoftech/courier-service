package com.courier.modules.pincodedemand.application;

import com.courier.modules.finance.domain.BranchDirectoryPort;
import com.courier.modules.support.application.NotificationService;
import com.courier.modules.support.domain.NotificationType;
import com.courier.shared.security.Roles;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Tells a branch's managers, in the app, about PIN codes they are getting. */
@Component
@RequiredArgsConstructor
class PincodePlanNotifier {

    private static final Set<String> HEADS = Set.of(Roles.BRANCH_MANAGER, Roles.HUB_MANAGER);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    private static final int NAMED = 20;

    private final BranchDirectoryPort directory;
    private final NotificationService notifications;

    void planned(UUID companyId, UUID branchId, String pincode, LocalDate from) {
        tell(companyId, branchId, "New PIN code from " + DAY.format(from),
                "You deliver PIN code " + pincode + " from " + DAY.format(from) + ".");
    }

    void cancelled(UUID companyId, UUID branchId, String pincode) {
        tell(companyId, branchId, "PIN code " + pincode + " is not coming to you",
                "The office changed the plan for PIN code " + pincode + ". You will not deliver there.");
    }

    void switchedOn(UUID companyId, UUID branchId, List<String> pincodes) {
        String named = String.join(", ", pincodes.stream().limit(NAMED).toList())
                + (pincodes.size() > NAMED ? " and " + (pincodes.size() - NAMED) + " more" : "");
        tell(companyId, branchId, "New PIN codes are on",
                "You deliver these PIN codes from today: " + named + ". A franchise sets their services and cut-off times in My PIN Codes.");
    }

    private void tell(UUID companyId, UUID branchId, String title, String message) {
        directory.usersWithAnyRole(companyId, branchId, HEADS).stream().distinct()
                .forEach(u -> notifications.notify(u, NotificationType.PINCODE_PLAN, title, message, null));
    }
}
