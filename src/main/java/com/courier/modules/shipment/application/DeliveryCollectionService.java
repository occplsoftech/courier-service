package com.courier.modules.shipment.application;

import com.courier.modules.finance.application.WalletService;
import com.courier.modules.finance.domain.BranchUserActivityPort.PaymentKind;
import com.courier.modules.finance.infrastructure.CompanyPaymentGatewayResolver;
import com.courier.modules.master.application.PaymentModeService;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.DeliveryAssignmentRepository;
import com.courier.modules.shipment.domain.DeliveryCollection;
import com.courier.modules.shipment.domain.DeliveryCollectionRepository;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import com.courier.shared.security.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What the delivery person collects at the door for a To-Pay / COD shipment, and how the customer paid it
 * (cash, or online through a Razorpay UPI QR).
 */
@Service
@RequiredArgsConstructor
public class DeliveryCollectionService {

    private static final String DELIVERY_ROLES = "hasAnyRole('" + Roles.COMPANY_ADMIN + "', '"
            + Roles.BRANCH_MANAGER + "', '" + Roles.OPERATOR + "', '" + Roles.DELIVERY_PERSON + "', '"
            + Roles.DELIVERY_OPERATOR + "')";

    private final DeliveryCollectionRepository repository;
    private final ShipmentRepository shipmentRepository;
    private final ShipmentChargeRepository chargeRepository;
    private final DeliveryAssignmentRepository assignmentRepository;
    private final PaymentModeService paymentModeService;
    private final CompanyPaymentGatewayResolver gatewayResolver;
    private final WalletService walletService;

    /**
     * What to collect, what kind of shipment it is, whether Online is on offer, and the collection recorded so far.
     *
     * @param kind       TO_PAY, COD or NONE (nothing to collect)
     * @param collection null until the delivery person has chosen how the customer pays
     */
    public record CollectionView(BigDecimal amount, String kind, boolean onlineAvailable, DeliveryCollection collection) {
    }

    @Transactional(readOnly = true)
    @PreAuthorize(DELIVERY_ROLES + OpsMenuAccess.DELIVER)
    public CollectionView view(UUID shipmentId) {
        UUID companyId = CompanyContext.requireCompanyId();
        Shipment shipment = shipmentRepository.findByIdWithinCompany(shipmentId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipmentId));
        requireAccess(shipment, companyId);
        PaymentMode mode = paymentModeService.getById(shipment.getPaymentModeId());
        BigDecimal amount = amountToCollect(shipment, mode);
        PaymentKind paymentKind = kindOf(mode);
        String kind = paymentKind == PaymentKind.TO_PAY || paymentKind == PaymentKind.COD ? paymentKind.name() : "NONE";
        return new CollectionView(amount, kind, onlineAvailable(companyId),
                repository.findByShipmentWithinCompany(shipmentId, companyId).orElse(null));
    }

    /** Online needs the company's own Razorpay keys. */
    public boolean onlineAvailable(UUID companyId) {
        return "RAZORPAY".equals(gatewayResolver.resolve(companyId).name());
    }

    /** What the delivery person collects: a COD shipment's COD amount, else To-Pay / COD freight; nothing otherwise. */
    @Transactional(readOnly = true)
    public BigDecimal amountToCollect(Shipment s, PaymentMode mode) {
        BigDecimal net = chargeRepository.findByShipmentIdWithinCompany(s.getId(), s.getCompanyId() != null
                        ? s.getCompanyId() : CompanyContext.requireCompanyId())
                .map(ShipmentCharge::getNetAmount).orElse(BigDecimal.ZERO);
        return amountToCollect(s, kindOf(mode), net);
    }

    /** The rule itself, for callers that already hold the net charge (the User Performance Report loads them in bulk). */
    public static BigDecimal amountToCollect(Shipment s, PaymentKind kind, BigDecimal netCharge) {
        BigDecimal net = netCharge == null ? BigDecimal.ZERO : netCharge;
        if (kind == PaymentKind.COD && s.getCodAmount() != null && s.getCodAmount().signum() > 0) {
            return s.getCodAmount();
        }
        if (kind == PaymentKind.COD || kind == PaymentKind.TO_PAY) {
            return net;
        }
        return BigDecimal.ZERO;
    }

    public static PaymentKind kindOf(PaymentMode mode) {
        if (mode.isRequiresCreditAccount()) return PaymentKind.CREDIT;
        if (mode.isCashOnDelivery()) return PaymentKind.COD;
        if (mode.isCollectAtDelivery()) return PaymentKind.TO_PAY;
        if (mode.isCollectAtBooking()) return PaymentKind.PAID;
        return PaymentKind.CREDIT;
    }

    /** The shipment's own delivery person, or office staff of the delivery branch (the wallet lookup enforces the branch). */
    private void requireAccess(Shipment shipment, UUID companyId) {
        DeliveryAssignment run = assignmentRepository.findByShipmentIdWithinCompany(shipment.getId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", shipment.getId()));
        AuthenticatedUser caller = SecurityUtils.requireCurrentUser();
        if (caller.isRider()) {
            if (!caller.userId().equals(run.getDeliveryUserId())) {
                throw new ResourceNotFoundException("Shipment", shipment.getId());
            }
            return;
        }
        walletService.getForBranch(run.getDeliveryBranchId() != null ? run.getDeliveryBranchId()
                : shipment.getDeliveryBranchId());
    }
}
