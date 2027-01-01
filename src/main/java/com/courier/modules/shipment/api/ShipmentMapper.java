package com.courier.modules.shipment.api;

import com.courier.modules.ewaybill.application.EwayBillService;
import com.courier.modules.ewaybill.application.command.EwayBillDataCommand;
import com.courier.modules.shipment.api.dto.AddShipmentDocumentRequest;
import com.courier.modules.shipment.api.dto.BranchCommissionSummaryResponse;
import com.courier.modules.shipment.api.dto.BranchPerformanceSummaryResponse;
import com.courier.modules.shipment.api.dto.CreateShipmentRequest;
import com.courier.modules.shipment.api.dto.EwayBillBookingRequest;
import com.courier.modules.shipment.api.dto.ShipmentChargeResponse;
import com.courier.modules.shipment.api.dto.ShipmentDocumentResponse;
import com.courier.modules.shipment.api.dto.ShipmentItemRequest;
import com.courier.modules.shipment.api.dto.ShipmentItemResponse;
import com.courier.modules.shipment.api.dto.ShipmentResponse;
import com.courier.modules.shipment.api.dto.ShipmentSearchRequest;
import com.courier.modules.shipment.api.dto.ShipmentStatusHistoryResponse;
import com.courier.modules.shipment.api.dto.ShipmentSummaryResponse;
import com.courier.modules.shipment.api.dto.ShipmentSummaryStatsResponse;
import com.courier.modules.shipment.api.dto.UpdateShipmentRequest;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.application.command.ShipmentItemCommand;
import com.courier.modules.shipment.application.command.UpdateShipmentCommand;
import com.courier.modules.shipment.application.storage.SignedLinks;
import com.courier.modules.shipment.domain.BranchCommissionSummary;
import com.courier.modules.shipment.domain.BranchPerformanceSummary;
import com.courier.modules.shipment.domain.DeliveryAssignment;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentAssetType;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentCriteria;
import com.courier.modules.shipment.domain.ShipmentDocument;
import com.courier.modules.shipment.domain.ShipmentItem;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.UserLookupPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Wire contract <-> application/domain types for Shipment Booking. */
@Component
@RequiredArgsConstructor
public class ShipmentMapper {

    private final UserLookupPort userLookup;
    private final SignedLinks links;
    /** Blanks credit (To Be Billed) amounts for users below company admin; absent in plain unit tests. */
    private com.courier.modules.shipment.application.CreditAmountPolicy creditAmounts;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setCreditAmounts(com.courier.modules.shipment.application.CreditAmountPolicy creditAmounts) {
        this.creditAmounts = creditAmounts;
    }

    /** Partner status from Shipway; absent in plain unit tests and when the Shipway module is not loaded. */
    private com.courier.modules.shipment.domain.PartnerStatusPort partnerStatuses;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPartnerStatuses(com.courier.modules.shipment.domain.PartnerStatusPort partnerStatuses) {
        this.partnerStatuses = partnerStatuses;
    }

    /** The outside courier's scans; optional for the same reason. */
    private com.courier.modules.shipment.domain.PartnerTrackingPort partnerTracking;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setPartnerTracking(com.courier.modules.shipment.domain.PartnerTrackingPort partnerTracking) {
        this.partnerTracking = partnerTracking;
    }

    /** The outside courier's status, place and scans, or null when Shipway does not track the shipment. */
    public com.courier.modules.shipment.domain.PartnerTracking courierTracking(Shipment s) {
        return partnerTracking == null ? null : partnerTracking.forShipment(s.getCompanyId(), s.getId(), s.getStatus()).orElse(null);
    }

    private java.util.Map<UUID, com.courier.modules.shipment.domain.PartnerStatus> partnerStatuses(java.util.Collection<UUID> ids) {
        if (partnerStatuses == null || ids.isEmpty()) {
            return java.util.Map.of();
        }
        return partnerStatuses.forShipments(ids);
    }

    /** True when the signed-in user must not see the amounts of a shipment paid by this mode. */
    public boolean hidesAmounts(UUID paymentModeId) {
        return creditAmounts != null && creditAmounts.hides(paymentModeId);
    }

    public CreateShipmentCommand toCommand(CreateShipmentRequest r) {
        return new CreateShipmentCommand(
                r.bookingBranchId(), r.manualShipmentNumber(),
                r.pickupPincode(), r.deliveryPincode(),
                r.senderName(), r.senderAddress(), r.senderContact(),
                r.receiverName(), r.receiverAddress(), r.receiverContact(),
                r.serviceTypeId(), r.packageTypeId(), r.paymentModeId(),
                r.shipmentType(), r.bookingDate(), r.declaredValue(), r.numberOfPackages(),
                r.remarks(), r.otherCharges(), r.odaCharge(), r.freightFactorOverride(), toItemCommands(r.items()),
                r.actualWeight(), r.length(), r.width(), r.height(),
                r.crossing(), r.crossingBranchIds(), r.crossingCharge(),
                r.invoiceValue(), toEwayBillData(r.ewayBill(), r.invoiceValue()),
                r.destinationAreaId(), r.ratePerKgOverride(),
                r.appointmentDelivery(), r.appointmentDate(), r.appointmentTimeSlot(),
                r.appointmentDeliveryCharge(), r.insuranceApplicable(),
                r.deliveryType(), r.doorDeliveryCharge(), r.flowType(), r.deliveryBranchId(),
                r.businessCustomerId(), r.codAmount(), r.finalAmount(), r.finalAmountReason(),
                toPicked(r.additionalCharges()),
                r.ucode(), Boolean.TRUE.equals(r.returnPickup()),
                r.bookedVia() != null && r.bookedVia().isScreen() ? r.bookedVia() : null,
                r.fovCharge(), r.fuelCharge(), r.carrierQuoteId());
    }

    private static List<com.courier.modules.charge.application.BookingChargeService.Picked> toPicked(
            List<CreateShipmentRequest.AdditionalCharge> charges) {
        return charges == null ? null : charges.stream()
                .map(a -> new com.courier.modules.charge.application.BookingChargeService.Picked(a.code(), a.amount()))
                .toList();
    }

    private static com.courier.modules.shipment.application.command.ShipmentEditForm toForm(UpdateShipmentRequest.Form f) {
        return f == null ? null : new com.courier.modules.shipment.application.command.ShipmentEditForm(
                f.shipmentNumber(), f.bookingBranchId(), f.businessCustomerId(), f.codAmount(), f.ucode(),
                Boolean.TRUE.equals(f.returnPickup()), toPicked(f.additionalCharges()), f.finalAmount(), f.finalAmountReason(),
                f.paymentMethod(), f.paymentReference(), f.crossing(), f.crossingBranchIds(), f.crossingCharge(),
                f.deliveryBranchId(), f.freightAmount(), f.chargeableWeight());
    }

    public UpdateShipmentCommand toCommand(UpdateShipmentRequest r) {
        return new UpdateShipmentCommand(
                r.version(),
                r.pickupPincode(), r.deliveryPincode(),
                r.senderName(), r.senderAddress(), r.senderContact(),
                r.receiverName(), r.receiverAddress(), r.receiverContact(),
                r.serviceTypeId(), r.packageTypeId(), r.paymentModeId(),
                r.shipmentType(), r.bookingDate(), r.declaredValue(), r.numberOfPackages(),
                r.remarks(), r.otherCharges(), r.odaCharge(), r.freightFactorOverride(), toItemCommands(r.items()),
                r.actualWeight(), r.length(), r.width(), r.height(),
                r.invoiceValue(), toEwayBillData(r.ewayBill(), r.invoiceValue()),
                r.destinationAreaId(), r.ratePerKgOverride(),
                r.appointmentDelivery(), r.appointmentDate(), r.appointmentTimeSlot(),
                r.appointmentDeliveryCharge(), r.insuranceApplicable(),
                r.deliveryType(), r.doorDeliveryCharge(), toForm(r.form()));
    }

    /** The shipment's own invoiceValue rides along as the E-Way Bill's invoiceValue too —
     *  not asked for twice on the wire. */
    private EwayBillDataCommand toEwayBillData(EwayBillBookingRequest r, java.math.BigDecimal invoiceValue) {
        if (r == null) {
            return null;
        }
        return new EwayBillDataCommand(r.ewayBillNumber(), r.invoiceNumber(), r.invoiceDate(),
                invoiceValue, r.documentType(), r.documentNumber(), r.documentDate(),
                r.transporterId(), r.vehicleNumber(), r.distance(), r.validFrom(), r.validUntil(),
                r.documentUrl(), r.remarks(), r.consignorGstin(), r.consigneeGstin());
    }

    private List<ShipmentItemCommand> toItemCommands(List<ShipmentItemRequest> items) {
        if (items == null) {
            return List.of();
        }
        return items.stream().map(i -> new ShipmentItemCommand(
                i.itemName(), i.quantity(), i.weight(), i.lengthCm(), i.widthCm(), i.heightCm(),
                i.declaredValue(), i.fragile(), i.dangerousGoods())).toList();
    }

    public ShipmentCriteria toCriteria(ShipmentSearchRequest r) {
        ShipmentSearchRequest safe = r == null ? ShipmentSearchRequest.empty() : r;
        return new ShipmentCriteria(safe.status(), safe.bookingBranchId(), safe.deliveryBranchId(),
                safe.currentLocationId(), safe.nextLocationId(),
                safe.manifestId(), safe.bookingDateFrom(), safe.bookingDateTo(),
                safe.deliveredDateFrom(), safe.deliveredDateTo(), safe.paymentModeId(), safe.search(),
                safe.toCity(), safe.unassignedDeliveryBranch(), safe.flowType(), safe.returnPickup(), safe.businessCustomerId());
    }

    public ShipmentService.AddDocumentCommand toCommand(AddShipmentDocumentRequest r) {
        return new ShipmentService.AddDocumentCommand(
                r.documentType(), r.documentName(), r.documentUrl(), r.remarks());
    }

    public ShipmentResponse toResponse(Shipment s, List<ShipmentItem> items,
                                       EwayBillService.EwayBillSnapshot ewayBill) {
        return toResponse(s, items, null, List.of(), ewayBill);
    }

    public ShipmentResponse toResponse(Shipment s, List<ShipmentItem> items, DeliveryAssignment pod,
                                       List<ShipmentAsset> assets, EwayBillService.EwayBillSnapshot ewayBill) {
        return new ShipmentResponse(
                s.getId(), s.getCompanyId(), s.getShipmentNumber(), s.getTrackingNumber(),
                s.getBookingDate(), s.getBookingBranchId(), s.getDeliveryBranchId(), s.getManifestId(),
                s.getFromCity(), s.getToCity(),
                s.getCurrentLocationId(), s.getNextLocationId(),
                s.getPickupPincode(), s.getDeliveryPincode(), s.getDestinationAreaId(),
                s.getSenderName(), s.getSenderAddress(), s.getSenderContact(),
                s.getReceiverName(), s.getReceiverAddress(), s.getReceiverContact(),
                s.getServiceTypeId(), s.getPackageTypeId(), s.getPaymentModeId(),
                s.getShipmentType(), s.getExpectedDeliveryDate(),
                s.getActualWeight(), s.getVolumetricWeight(), s.getChargeableWeight(), s.getMinWeightApplied(),
                s.getDeclaredValue(), s.getNumberOfPackages(), s.getStatus(), s.getRemarks(),
                s.isAppointmentDelivery(), s.getAppointmentDate(), s.getAppointmentTimeSlot(),
                s.isInsuranceApplicable(), s.getDeliveryType(),
                pod != null ? pod.getDeliveredAt() : null,
                latestAssetUrl(assets, ShipmentAssetType.POD, "PHOTO"),
                latestAssetUrl(assets, ShipmentAssetType.POD, "SIGNATURE"),
                latestAssetUrl(assets, ShipmentAssetType.BOOKING, "PHOTO"),
                s.getInvoiceValue(), s.isEwayBillRequired(), toEwayBillInfo(ewayBill),
                s.getCreatedBy(), createdByName(s), s.getCreatedAt(), s.getUpdatedBy(), s.getUpdatedAt(), s.getVersion(),
                s.getFlowType() == null ? null : s.getFlowType().name(),
                items.stream().map(this::toResponse).toList(),
                s.getForwardState() == null ? null : new ShipmentResponse.ForwardInfo(s.getForwardProvider(), s.getForwardService(),
                        s.getForwardState(), s.getForwardAwb(), s.getForwardLabelUrl(), s.getForwardCost(), s.getForwardedAt(), s.getForwardNote()),
                undelivered(s), s.getCodAmount(), s.getCodCollectedAt(), rto(s), s.isReturnPickup(), s.getForwarderNumber(), s.getUcode(),
                podOverride(pod), installation(s), international(s),
                pod != null && s.getForwarderNumber() != null && !s.getForwarderNumber().isBlank()
                        ? partnerStatuses(List.of(s.getId())).get(s.getId()) : null,
                s.isDefaultRate(), s.isRatePending(),
                s.isForPartnerCarrier() ? new ShipmentResponse.PartnerCarrier(s.getCarrierProvider(), s.getCarrierServiceName()) : null);
    }

    static ShipmentResponse.InternationalInfo international(Shipment s) {
        if (!s.isInternational()) {
            return null;
        }
        return new ShipmentResponse.InternationalInfo(s.getIntlDirection(), s.getIntlCourierName(), s.getIntlForwarder(),
                s.getDestinationCountryCode(), s.getDestinationCountryName(), s.getReceiverCompany(), s.getReceiverEmail(),
                s.getReceiverZipcode(), s.getIntlBillType(), s.getIntlPayBy());
    }

    private static ShipmentResponse.InstallationInfo installation(Shipment s) {
        return !s.isInstallationRequired() ? null : new ShipmentResponse.InstallationInfo(
                s.getInstallationStatus() == null ? null : s.getInstallationStatus().name(), s.getInstallationCharge(),
                s.getInstallationRecordedAt());
    }

    /** The office's POD override on this delivery, or null when none was used. */
    private ShipmentResponse.PodOverrideInfo podOverride(DeliveryAssignment pod) {
        if (pod == null || pod.getPodOverrideReason() == null) {
            return null;
        }
        String byName = userLookup.findUser(pod.getPodOverrideBy(), pod.getCompanyId())
                .map(UserLookupPort.UserRef::fullName)
                .orElse(null);
        return new ShipmentResponse.PodOverrideInfo(pod.getPodOverrideReason().name(), pod.getPodOverrideNote(),
                pod.getPodOverrideBy(), byName, pod.getPodOverrideAt());
    }

    static ShipmentResponse.RtoInfo rto(Shipment s) {
        if (!s.isRto()) {
            return null;
        }
        boolean back = s.getStatus() == com.courier.modules.shipment.domain.ShipmentStatus.IN_SCAN
                && java.util.Objects.equals(s.getCurrentLocationId(), s.getBookingBranchId());
        return new ShipmentResponse.RtoInfo(s.getRtoStartedAt(), back, s.getRtoDeliveredAt(), s.getRtoHandedTo());
    }

    /** The last failed delivery attempt, or null when none failed. */
    private static ShipmentResponse.UndeliveredInfo undelivered(Shipment s) {
        return s.getFailedAttempts() <= 0 ? null : new ShipmentResponse.UndeliveredInfo(s.getFailedAttempts(),
                s.getUndeliveredReason() == null ? null : s.getUndeliveredReason().name(),
                s.getUndeliveredReason() == null ? null : s.getUndeliveredReason().getLabel(), s.getUndeliveredNote(),
                s.getUndeliveredAt(), s.isUndeliveredOpen(), s.isReturnDue());
    }

    private String createdByName(Shipment s) {
        return userLookup.findUser(s.getCreatedBy(), s.getCompanyId())
                .map(UserLookupPort.UserRef::fullName)
                .orElse(null);
    }

    private ShipmentResponse.EwayBillInfo toEwayBillInfo(EwayBillService.EwayBillSnapshot s) {
        if (s == null) {
            return null;
        }
        return new ShipmentResponse.EwayBillInfo(s.id(), s.ewayBillNumber(), s.status(),
                s.invoiceValue(), s.validFrom(), s.validUntil(), links.of(s.documentUrl()), s.lastError());
    }

    /** Assets arrive newest-first ({@code ShipmentAssetRepository}'s own ordering) — the
     *  first match for this (type, kind) pair is the current one. */
    private String latestAssetUrl(List<ShipmentAsset> assets, ShipmentAssetType type, String kind) {
        return assets.stream()
                .filter(a -> a.getAssetType() == type && kind.equals(a.getKind()))
                .findFirst()
                .map(ShipmentAsset::getAssetUrl)
                .map(links::of)
                .orElse(null);
    }

    public ShipmentSummaryStatsResponse toSummaryStats(com.courier.modules.shipment.domain.ShipmentSummaryStats s) {
        return new ShipmentSummaryStatsResponse(
                s.totalCount(), s.totalChargeableWeight(), s.totalNetAmount(), s.statusCounts());
    }

    public BranchCommissionSummaryResponse toCommissionSummary(BranchCommissionSummary s) {
        return new BranchCommissionSummaryResponse(s.bookingBranchId(), s.shipmentCount(), s.totalNetAmount(),
                s.commissionOnBasicFreight(), s.branchCommissionOnOtherAmount(),
                s.companyCommissionOnBasicFreight(), s.totalCommission());
    }

    public BranchPerformanceSummaryResponse toBranchPerformance(BranchPerformanceSummary s) {
        return new BranchPerformanceSummaryResponse(s.bookingBranchId(), s.shipmentCount(), s.deliveredCount(),
                s.inTransitCount(), s.returnedCount(), s.cancelledCount(),
                s.totalChargeableWeight(), s.totalNetAmount());
    }

    public com.courier.modules.shipment.api.dto.VendorAuditRowResponse toVendorAuditRow(
            com.courier.modules.shipment.domain.VendorAuditRow r) {
        return new com.courier.modules.shipment.api.dto.VendorAuditRowResponse(
                r.branchId(), r.paidOrderCount(), r.paidOrderQuantity(), r.paidOrderAmount(),
                r.topayOrderCount(), r.topayOrderQuantity(), r.topayOrderAmount(),
                r.paidCommission(), r.deliveryCommission(), r.totalBookedOrderCount(), r.totalDeliveredOrderCount(),
                r.bookingTotalCommission(), r.deliveryTotalCommission(),
                r.odaCharges(), r.otherCharges(), r.cancelledOrderCount());
    }

    public ShipmentSummaryResponse toSummary(Shipment s, BigDecimal netAmount, ShipmentCharge charge,
                                             Instant deliveredAt, String invoiceNumber, Instant receivedAt,
                                             String ewayBillNumber) {
        return toSummary(s, netAmount, charge, deliveredAt, invoiceNumber, receivedAt, ewayBillNumber, List.of());
    }

    /** As above, with the sizes of the shipment's {@code items}. */
    public ShipmentSummaryResponse toSummary(Shipment s, BigDecimal netAmount, ShipmentCharge charge,
                                             Instant deliveredAt, String invoiceNumber, Instant receivedAt,
                                             String ewayBillNumber, List<ShipmentItem> items) {
        return toSummary(s, netAmount, charge, deliveredAt, invoiceNumber, receivedAt, ewayBillNumber, items, null, null);
    }

    /** As above, with the delivery district and state (the shipment list: Shipment Booking report's Full Address / District). */
    public ShipmentSummaryResponse toSummary(Shipment s, BigDecimal netAmount, ShipmentCharge charge,
                                             Instant deliveredAt, String invoiceNumber, Instant receivedAt,
                                             String ewayBillNumber, List<ShipmentItem> items, String deliveryDistrict,
                                             String deliveryState) {
        return toSummary(s, netAmount, charge, deliveredAt, invoiceNumber, receivedAt, ewayBillNumber, items, deliveryDistrict,
                deliveryState, null);
    }

    /** As above, with who delivered it (the Shipment Booking report's Delivery Operator). */
    public ShipmentSummaryResponse toSummary(Shipment s, BigDecimal netAmount, ShipmentCharge charge,
                                             Instant deliveredAt, String invoiceNumber, Instant receivedAt,
                                             String ewayBillNumber, List<ShipmentItem> items, String deliveryDistrict,
                                             String deliveryState, String deliveredBy) {
        List<ShipmentSummaryResponse.BoxSize> boxes = items.stream()
                .filter(i -> i.getLengthCm() != null || i.getWidthCm() != null || i.getHeightCm() != null)
                .map(i -> new ShipmentSummaryResponse.BoxSize(i.getQuantity(), i.getLengthCm(), i.getWidthCm(), i.getHeightCm()))
                .toList();
        if (hidesAmounts(s.getPaymentModeId())) {
            netAmount = null;
            charge = null;
        }
        return new ShipmentSummaryResponse(
                s.getId(), s.getShipmentNumber(), s.getTrackingNumber(), s.getBookingDate(),
                s.getBookingBranchId(), s.getDeliveryBranchId(), s.getCurrentLocationId(), s.getNextLocationId(),
                s.getFromCity(), s.getToCity(),
                s.getManifestId(), s.getPaymentModeId(), s.getDeliveryType(),
                s.getSenderName(), s.getSenderContact(), s.getReceiverName(), s.getReceiverContact(),
                s.getChargeableWeight(), netAmount,
                charge == null ? null : charge.getTotalCommission(),
                charge == null ? null : charge.getCommissionOnBasicFreight(),
                charge == null ? null : charge.getBranchCommissionOnOtherAmount(),
                charge == null ? null : charge.getCompanyCommissionOnBasicFreight(),
                s.getStatus(), deliveredAt, s.getCreatedAt(), s.getVersion(), invoiceNumber, receivedAt,
                ewayBillNumber, s.getNumberOfPackages(), undelivered(s), s.getCodAmount(), s.isRto(), s.isReturnPickup(),
                s.getActualWeight(), s.getReceiverAddress(), s.getForwarderNumber(),
                s.getServiceTypeId(), s.getDeliveryPincode(), s.getDestinationAreaId(),
                s.getPickupPincode(), s.getForwardProvider(), s.getForwardAwb(), boxes.isEmpty() ? null : boxes,
                deliveryDistrict, deliveryState, s.getCarrierServiceName(), deliveredBy);
    }

    public ShipmentItemResponse toResponse(ShipmentItem i) {
        return new ShipmentItemResponse(
                i.getId(), i.getItemName(), i.getQuantity(), i.getWeight(),
                i.getLengthCm(), i.getWidthCm(), i.getHeightCm(),
                i.getDeclaredValue(), i.isFragile(), i.isDangerousGoods());
    }

    /** The charge breakup, or one without the rate-card amounts when the viewer may not see this credit shipment's. */
    public ShipmentChargeResponse toResponse(ShipmentService.ShipmentCharges c, UUID paymentModeId) {
        if (!hidesAmounts(paymentModeId)) {
            return toResponse(c);
        }
        var ch = c.charge();
        return hiddenCharges(ch.getShipmentId(), ch.getOtherCharges(), ch.getAppointmentDeliveryCharge(),
                ch.getDoorDeliveryCharge(), ch.getCodCharge());
    }

    /** A credit shipment's charges as a branch user gets them: no freight, tax, total or rate card. */
    public static ShipmentChargeResponse hiddenCharges(UUID shipmentId) {
        return hiddenCharges(shipmentId, null, null, null, null);
    }

    /**
     * Only what an edit sends back unchanged is kept: the Other, Appointment and Door-delivery charges the clerk typed at
     * booking, and the COD charge (an edit reads it to keep COD ticked). The screens show none of it ({@code amountsHidden}).
     */
    private static ShipmentChargeResponse hiddenCharges(UUID shipmentId, java.math.BigDecimal other,
                                                       java.math.BigDecimal appointment, java.math.BigDecimal door,
                                                       java.math.BigDecimal cod) {
        return new ShipmentChargeResponse(shipmentId, null, null, null, null, null, null, List.of(), null, null, null,
                other, appointment, door, null, null, null, null, null, null, null, null, null, null, null, cod, null, null, true);
    }

    public ShipmentChargeResponse toResponse(ShipmentService.ShipmentCharges c) {
        return new ShipmentChargeResponse(
                c.charge().getShipmentId(),
                c.charge().getFreight(), c.charge().getFuelCharge(), c.charge().getHandlingCharge(),
                c.charge().getOdaCharge(), c.charge().getInsuranceCharge(), c.charge().getApplicableCharges(),
                c.applicableChargeLines().stream()
                        .map(l -> new ShipmentChargeResponse.ApplicableChargeLine(l.chargeName(), l.amount()))
                        .toList(),
                c.charge().getGstAmount(),
                c.charge().getDiscountAmount(), c.charge().getRoundOff(), c.charge().getOtherCharges(),
                c.charge().getAppointmentDeliveryCharge(), c.charge().getDoorDeliveryCharge(),
                c.charge().getToPayCharge(),
                c.charge().getCommissionOnBasicFreight(), c.charge().getBranchCommissionOnOtherAmount(),
                c.charge().getCompanyCommissionOnBasicFreight(), c.charge().getTotalCommission(),
                c.charge().getNetAmount(),
                c.charge().getMatchedRouteId(), c.matchedRouteCode(),
                c.charge().getMatchedRateId(), c.matchedRateCode(),
                c.charge().getAppliedFreightFactor(), c.charge().getCodCharge(),
                c.charge().getSystemNetAmount(), c.charge().getFinalAmountReason(), false);
    }

    public com.courier.modules.shipment.api.dto.BookingPreviewResponse toResponse(ShipmentService.BookingPreview p) {
        return new com.courier.modules.shipment.api.dto.BookingPreviewResponse(toResponse(p.charges()),
                p.actualWeight(), p.volumetricWeight(), p.chargeableWeight(), p.destinationCityName(),
                p.weightSlabLabel(), p.ratePerKg(), p.ewayBillRequired(), p.walletSufficient(), p.walletAvailable());
    }

    /** The timeline, oldest first, each step also saying whether it was a failed attempt, a new try or part of a return. */
    public List<ShipmentStatusHistoryResponse> toHistory(List<ShipmentStatusHistory> history, java.util.Map<UUID, String> manifestTo) {
        List<com.courier.modules.shipment.domain.DeliveryJourney.Step> steps =
                com.courier.modules.shipment.domain.DeliveryJourney.of(history);
        return java.util.stream.IntStream.range(0, history.size())
                .mapToObj(i -> toResponse(history.get(i), steps.get(i), manifestTo)).toList();
    }

    private static ShipmentStatusHistoryResponse toResponse(ShipmentStatusHistory h,
                                                            com.courier.modules.shipment.domain.DeliveryJourney.Step step,
                                                            java.util.Map<UUID, String> manifestTo) {
        return new ShipmentStatusHistoryResponse(
                h.getId(), h.getStatus(), h.getPreviousStatus(), h.getRemarks(),
                h.getBranchId(), h.getManifestId(), h.getVehicleId(),
                h.getChangedBy(), h.getChangedAt(),
                step == null ? null : step.kind(), step == null ? null : step.title(),
                h.getManifestId() == null ? null : manifestTo.get(h.getManifestId()));
    }

    public com.courier.modules.shipment.api.dto.BulkMovementResponse toResponse(
            ShipmentService.BulkMovementResult r) {
        List<com.courier.modules.shipment.api.dto.MovementOutcomeResponse> results = r.results().stream()
                .map(o -> new com.courier.modules.shipment.api.dto.MovementOutcomeResponse(
                        o.reference(), o.success(), o.message()))
                .toList();
        return new com.courier.modules.shipment.api.dto.BulkMovementResponse(
                results, r.successCount(), r.failureCount(), r.drsNumber(), r.shortageTicketNumber());
    }

    public com.courier.modules.shipment.api.dto.TimelineStepResponse toResponse(ShipmentService.TimelineStep s) {
        return new com.courier.modules.shipment.api.dto.TimelineStepResponse(
                s.status(), s.label(), s.changedAt(), s.changedBy(), s.completed());
    }

    public com.courier.modules.shipment.api.dto.DrsSummaryResponse toResponse(ShipmentService.DrsSummary s) {
        return new com.courier.modules.shipment.api.dto.DrsSummaryResponse(
                s.deliveryUserId(), s.deliveryBranchId(), s.runDate(), s.drsNumber(),
                s.shipmentCount(), s.deliveredCount(), s.pendingCount(), s.coLoaderId(), s.failedCount(),
                s.vendorBranchId(), s.selfMade(),
                s.verification() == null ? null : s.verification().verifiedBy(),
                s.verification() == null ? null : s.verification().verifiedByName(),
                s.verification() == null ? null : s.verification().verifiedAt());
    }

    public com.courier.modules.shipment.api.dto.DrsDetailResponse toResponse(ShipmentService.DrsDetail d) {
        return new com.courier.modules.shipment.api.dto.DrsDetailResponse(
                d.deliveryUserId(), d.deliveryBranchId(), d.runDate(), d.drsNumber(),
                withPartnerStatus(d.shipments()), d.vehicleId(), d.selfMade(),
                d.verification() == null ? null : d.verification().verifiedBy(),
                d.verification() == null ? null : d.verification().verifiedByName(),
                d.verification() == null ? null : d.verification().verifiedAt());
    }

    private List<com.courier.modules.shipment.api.dto.DrsShipmentRowResponse> withPartnerStatus(
            List<ShipmentService.DrsShipmentRow> rows) {
        java.util.Map<UUID, com.courier.modules.shipment.domain.PartnerStatus> statuses = partnerStatuses(rows.stream()
                .filter(r -> r.forwarderNumber() != null).map(ShipmentService.DrsShipmentRow::shipmentId).toList());
        return rows.stream().map(r -> toResponse(r, statuses.get(r.shipmentId()))).toList();
    }

    private com.courier.modules.shipment.api.dto.DrsShipmentRowResponse toResponse(
            ShipmentService.DrsShipmentRow r, com.courier.modules.shipment.domain.PartnerStatus partnerStatus) {
        return new com.courier.modules.shipment.api.dto.DrsShipmentRowResponse(
                r.shipmentId(), r.shipmentNumber(), r.trackingNumber(),
                r.receiverName(), r.receiverAddress(), r.receiverContact(), r.paymentModeId(),
                hidesAmounts(r.paymentModeId()) ? null : r.netAmount(), r.status(), r.deliveredAt(), r.ewayBillNumber(), r.fromCity(), r.toCity(),
                r.codAmount(), r.deliveryPincode(), r.numberOfPackages(), r.actualWeight(), r.forwarderNumber(), partnerStatus,
                r.bookingDate());
    }

    public ShipmentDocumentResponse toResponse(ShipmentDocument d) {
        return new ShipmentDocumentResponse(
                d.getId(), d.getDocumentType(), d.getDocumentName(), links.of(d.getDocumentUrl()),
                d.getRemarks(), d.getCreatedBy(), d.getCreatedAt());
    }

    public com.courier.modules.shipment.api.dto.PodAttachmentResponse toPodAttachment(
            com.courier.modules.shipment.domain.ShipmentAsset a) {
        String name = a.getCreatedBy() == null ? null : userLookup.findUser(a.getCreatedBy(), a.getCompanyId())
                .map(UserLookupPort.UserRef::fullName).orElse(null);
        String url = a.getAssetUrl() == null ? "" : a.getAssetUrl().toLowerCase(java.util.Locale.ROOT);
        return new com.courier.modules.shipment.api.dto.PodAttachmentResponse(a.getId(),
                "ATT_PROOF".equals(a.getKind()) ? "PROOF" : "POD", links.of(a.getAssetUrl()),
                url.contains(".pdf"), a.getCreatedAt(), a.getCreatedBy(), name);
    }
}
