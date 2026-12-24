package com.courier.modules.partnerapplication.domain;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/** The three department approvals an application needs before it is APPROVED, in the order they are given:
 * each waits for the one before it. ADMIN_LEGAL is the Accounts step (the Admin and Legal departments may decide it too). */
public enum ApprovalStep {
    ADMIN_LEGAL("Accounts", Pattern.compile("admin|account|legal")),
    TECH("IT & Tech", Pattern.compile("tech|\\bit\\b|information technology")),
    OPERATION("Operation", Pattern.compile("operation|\\bops\\b"));

    private final String label;
    private final Pattern department;

    ApprovalStep(String label, Pattern department) {
        this.label = label;
        this.department = department;
    }

    public String label() {
        return label;
    }

    /** The step a department decides, matched on its name or code ("Operations", "IT", "Accounts"...). */
    public static Optional<ApprovalStep> forDepartment(String nameOrCode) {
        if (nameOrCode == null || nameOrCode.isBlank()) {
            return Optional.empty();
        }
        String d = nameOrCode.toLowerCase(Locale.ROOT).replace('_', ' ').replace('-', ' ');
        for (ApprovalStep s : values()) {
            if (s.department.matcher(d).find()) {
                return Optional.of(s);
            }
        }
        return Optional.empty();
    }
}
