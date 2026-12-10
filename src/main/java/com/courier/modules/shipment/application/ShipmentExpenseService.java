package com.courier.modules.shipment.application;

import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentExpense;
import com.courier.modules.shipment.domain.ShipmentExpenseRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

/**
 * Additional charges / expenses added to a shipment after booking, each with a reason. Billed on the customer's
 * invoice with the shipment, as entered (no GST). Editable until the shipment is on a live invoice.
 */
@Service
@RequiredArgsConstructor
public class ShipmentExpenseService {

    static final String WRITERS = "hasAnyRole('COMPANY_ADMIN', 'BRANCH_MANAGER', 'BOOKING_OPERATOR')";
    static final BigDecimal MAX_AMOUNT = new BigDecimal("9999999.99");

    private final ShipmentExpenseRepository expenses;
    private final ShipmentRepository shipments;

    public record ExpenseList(List<ShipmentExpense> items, BigDecimal total, boolean billed) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize("isAuthenticated()")
    public ExpenseList list(UUID shipmentId) {
        UUID companyId = requireCompany();
        load(shipmentId, companyId);
        List<ShipmentExpense> items = expenses.findByShipment(companyId, shipmentId);
        return new ExpenseList(items, total(items), billed(shipmentId));
    }

    @Transactional
    @PreAuthorize(WRITERS)
    public ShipmentExpense add(UUID shipmentId, BigDecimal amount, String reason) {
        UUID companyId = requireCompany();
        Shipment shipment = load(shipmentId, companyId);
        if (shipment.getStatus() == ShipmentStatus.CANCELLED) {
            throw new BusinessRuleException("This shipment is cancelled: no charge can be added.");
        }
        requireNotBilled(shipmentId);
        if (amount == null || amount.signum() <= 0) {
            throw new BusinessRuleException("Enter an amount greater than zero.");
        }
        BigDecimal value = amount.setScale(2, RoundingMode.HALF_UP);
        if (value.compareTo(MAX_AMOUNT) > 0) {
            throw new BusinessRuleException("The amount is too large.");
        }
        String why = reason == null ? "" : reason.trim();
        if (why.isEmpty()) {
            throw new BusinessRuleException("Enter the reason for this charge.");
        }
        if (why.length() > 255) {
            throw new BusinessRuleException("The reason can be at most 255 characters.");
        }
        return expenses.save(ShipmentExpense.builder().shipmentId(shipmentId).amount(value).reason(why).build());
    }

    @Transactional
    @PreAuthorize(WRITERS)
    public void remove(UUID shipmentId, UUID expenseId) {
        UUID companyId = requireCompany();
        load(shipmentId, companyId);
        requireNotBilled(shipmentId);
        ShipmentExpense e = expenses.findById(expenseId)
                .filter(x -> companyId.equals(x.getCompanyId()) && shipmentId.equals(x.getShipmentId()) && !x.isDeleted())
                .orElseThrow(() -> new ResourceNotFoundException("Expense", expenseId));
        e.softDelete(SecurityUtils.requireCurrentUser().userId());
        expenses.save(e);
    }

    private boolean billed(UUID shipmentId) {
        return expenses.countLiveInvoiceLines(TimeOrderedUuid.toBytes(shipmentId)) > 0;
    }

    private void requireNotBilled(UUID shipmentId) {
        if (billed(shipmentId)) {
            throw new BusinessRuleException("This shipment is already on an invoice: its charges can no longer be changed.");
        }
    }

    private Shipment load(UUID shipmentId, UUID companyId) {
        return shipments.findByIdWithinCompany(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipmentId));
    }

    static BigDecimal total(List<ShipmentExpense> items) {
        return items.stream().map(ShipmentExpense::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
    }

    private static UUID requireCompany() {
        return CompanyContext.getCompanyId().orElseThrow(() -> new BusinessRuleException("No company is bound to this request."));
    }
}
