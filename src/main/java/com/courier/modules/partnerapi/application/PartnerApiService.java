package com.courier.modules.partnerapi.application;

import com.courier.modules.company.application.BranchService;
import com.courier.modules.company.domain.Branch;
import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.districtfreight.domain.NetworkCoveragePort;
import com.courier.modules.ewaybill.application.command.EwayBillDataCommand;
import com.courier.modules.master.application.PincodeLocation;
import com.courier.modules.master.application.PincodeService;
import com.courier.modules.master.domain.MasterDataCriteria;
import com.courier.modules.master.domain.MasterDataEntity;
import com.courier.modules.master.domain.MasterDataSpecifications;
import com.courier.modules.master.domain.MasterStatus;
import com.courier.modules.master.domain.PackageType;
import com.courier.modules.master.domain.PackageTypeRepository;
import com.courier.modules.master.domain.PaymentMode;
import com.courier.modules.master.domain.PaymentModeRepository;
import com.courier.modules.master.domain.ServiceType;
import com.courier.modules.master.domain.ServiceTypeRepository;
import com.courier.modules.partnerapi.domain.PartnerApiSettings;
import com.courier.modules.partnerapi.domain.PartnerApiSettingsRepository;
import com.courier.modules.partnerapi.domain.PartnerOrder;
import com.courier.modules.partnerapi.domain.PartnerOrderRepository;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.application.command.CreateShipmentCommand;
import com.courier.modules.shipment.application.command.ShipmentItemCommand;
import com.courier.modules.shipment.domain.DeliveryType;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentCharge;
import com.courier.modules.shipment.domain.ShipmentChargeRepository;
import com.courier.modules.shipment.domain.ShipmentRepository;
import com.courier.modules.shipment.domain.ShipmentStatusHistory;
import com.courier.modules.shipment.domain.ShipmentType;
import com.courier.modules.tariff.application.TariffZoneService;
import com.courier.modules.tariff.domain.TariffChargeRuleRepository;
import com.courier.modules.tariff.domain.TariffRateCard;
import com.courier.modules.tariff.domain.TariffRateCardRepository;
import com.courier.modules.tariff.domain.TariffRateSlab;
import com.courier.modules.tariff.domain.TariffRateSlabRepository;
import com.courier.modules.tariff.domain.TariffStatus;
import com.courier.modules.tariff.domain.TariffZone;
import com.courier.modules.tariff.domain.TariffZoneRepository;
import com.courier.modules.tariff.domain.ZoneUsage;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import com.courier.shared.exception.ResourceNotFoundException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * What a partner's own system can do through the partner API (owner, 2026-12-02: GrandSpeed). Every call runs for the one
 * business customer the access key belongs to ({@link PartnerCaller}); nothing here reaches another customer's data.
 *
 * <ul>
 *   <li>Serviceable pincodes are only those assigned to the customer (pincodes, or every pincode of a city), and that the
 *       pincode master serves.</li>
 *   <li>Every booking is a credit (TBB) booking at the customer's own rates, booked at the customer's API branch (the pickup
 *       hub), with the AWB {@code PREFIX-000001} from the customer's own series.</li>
 *   <li>A booking is idempotent on the customer's order number: the same order number again returns the shipment it booked.</li>
 *   <li>A quote prices exactly as a booking would: the booking is run and rolled back.</li>
 * </ul>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PartnerApiService {

    private static final int MAX_BULK = 100;

    private final PartnerApiSettingsRepository settingsRepository;
    private final PartnerOrderRepository orders;
    private final PartnerAreas areas;
    private final CustomerPortalLookup customers;
    private final BranchService branchService;
    private final ShipmentService shipmentService;
    private final ShipmentRepository shipmentRepository;
    private final ShipmentChargeRepository chargeRepository;
    private final ServiceTypeRepository serviceTypes;
    private final PackageTypeRepository packageTypes;
    private final PaymentModeRepository paymentModes;
    private final NetworkCoveragePort coverage;
    private final PincodeService pincodeService;
    private final com.courier.modules.master.application.PincodeDemandLog demand;
    private final TariffZoneService zoneService;
    private final TariffZoneRepository zones;
    private final TariffRateCardRepository cards;
    private final TariffRateSlabRepository slabs;
    private final TariffChargeRuleRepository chargeRules;
    private final PartnerStatus partnerStatus;

    /** States and cities; optional so hand-built instances (tests) still work. */
    private com.courier.modules.tariff.application.PlaceNamePort placeNames;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void setPlaceNames(com.courier.modules.tariff.application.PlaceNamePort placeNames) {
        this.placeNames = placeNames;
    }
    private final PlatformTransactionManager txManager;

    @PersistenceContext
    private EntityManager em;

    // ------------------------------------------------------------------ requests / responses

    public record Party(String name, String phone, String address, String pincode) {
    }

    public record Parcel(Integer pieces, BigDecimal weightKg, BigDecimal lengthCm, BigDecimal widthCm, BigDecimal heightCm,
                         BigDecimal declaredValue, String description) {
    }

    public record Invoice(String number, LocalDate date, BigDecimal value, String ewayBillNumber, String consignorGstin,
                          String consigneeGstin) {
    }

    /** A booking. {@code service}: a service code from /serviceability (e.g. SURFACE, AIR); {@code packageType}: DOC or NON-DOC. */
    public record BookRequest(String orderNumber, String service, String packageType, Party sender, Party consignee,
                              Parcel parcel, Invoice invoice, String remarks) {
    }

    public record QuoteRequest(String deliveryPincode, String service, String packageType, Integer pieces, BigDecimal weightKg,
                               BigDecimal lengthCm, BigDecimal widthCm, BigDecimal heightCm, BigDecimal declaredValue) {
    }

    public record Charges(BigDecimal freight, BigDecimal fuel, BigDecimal oda, BigDecimal insurance, BigDecimal otherCharges,
                          BigDecimal gst, BigDecimal roundOff, BigDecimal total, BigDecimal chargeableWeightKg) {
    }

    public record Booked(String awb, String orderNumber, boolean created, String status, Instant bookedAt, Charges charges) {
    }

    public record BulkRow(int index, String orderNumber, boolean ok, String awb, boolean created, String error, Charges charges) {
    }

    public record ServiceOption(String code, String name, String packageType, boolean document, boolean serviceable, boolean oda,
                                Integer tatHours) {
    }

    public record Serviceability(String pincode, boolean serviceable, String reason, String city, String district, String zone,
                                 List<ServiceOption> services) {
    }

    public record PincodeRow(String pincode, String city, String district, String state, boolean oda, String zone) {
    }

    public record PincodePage(List<PincodeRow> pincodes, int page, int size, long total) {
    }

    public record Slab(BigDecimal fromKg, BigDecimal toKg, String rateType, BigDecimal rate, BigDecimal stepKg) {
    }

    /** {@code toCity} / {@code toDistrict} / {@code toState}: the rate is for that city, district or state only and is used before the zone's. */
    public record Lane(String toZone, String service, String packageType, List<Slab> slabs, String toState, String toCity, String toDistrict) {
    }

    public record ChargeRule(String code, String name, String method, BigDecimal value, BigDecimal min, BigDecimal max) {
    }

    public record RateCard(String code, String fromZone, LocalDate effectiveFrom, LocalDate effectiveTo, BigDecimal gstPercent,
                           Integer volumetricDivisor, List<Lane> lanes, List<ChargeRule> charges) {
    }

    public record TrackingEvent(String event, String description, Instant at, String location) {
    }

    public record Pod(String receiverName, String receiverRelation, Instant deliveredAt, List<String> files) {
    }

    public record ShipmentView(String awb, String orderNumber, String status, String statusDescription, Instant bookedAt,
                               String consigneeName, String deliveryPincode, String destinationCity, Integer pieces,
                               BigDecimal weightKg, Charges charges, List<TrackingEvent> events, Pod pod) {
    }

    // ------------------------------------------------------------------ pincodes & rates

    public Serviceability serviceability(String pincodeText) {
        PartnerCaller caller = PartnerCaller.require();
        String pincode = pincode(pincodeText, "pincode");
        PincodeLocation location = pincodeService.location(pincode).orElse(null);
        Map<String, String> place = location == null ? Map.of() : areas.place(pincode);
        String zone = zoneService.resolve(pincode, ZoneUsage.TO).map(r -> r.zone().getCode()).orElse(null);
        if (location == null) {
            return new Serviceability(pincode, false, "Unknown pincode.", null, null, null, List.of());
        }
        if (!areas.allowed(caller.companyId(), caller.customerId(), pincode, location.cityId())) {
            return new Serviceability(pincode, false, "Not in your serviceable area. Ask OCCPL to add it.",
                    place.get("city"), place.get("district"), zone, List.of());
        }
        if (!location.serviceable()) {
            demand.missed(pincode, null, null, caller.customerId(), null);
            return new Serviceability(pincode, false, "Not serviceable.", place.get("city"), place.get("district"), zone, List.of());
        }
        List<ServiceOption> options = new ArrayList<>();
        Lookups l = lookups(caller.companyId());
        for (ServiceType st : l.services) {
            for (PackageType pt : l.packages) {
                coverage.coverage(pincode, st.getId(), pt.getId()).ifPresent(c -> options.add(new ServiceOption(st.getCode(),
                        st.getName(), pt.getCode(), pt.isDocumentType(), c.serviceable(),
                        c.oda() != null ? c.oda() : location.odaApplicable(), c.tatHours())));
            }
        }
        boolean any = options.isEmpty() || options.stream().anyMatch(ServiceOption::serviceable);
        return new Serviceability(pincode, any, any ? null : "No service delivers here.", place.get("city"), place.get("district"),
                zone, options);
    }

    public PincodePage pincodes(int page, int size) {
        PartnerCaller caller = PartnerCaller.require();
        int s = Math.max(1, Math.min(size <= 0 ? 500 : size, 2000));
        int p = Math.max(0, page);
        PartnerAreas.Page rows = areas.pincodes(caller.companyId(), caller.customerId(), p, s);
        return new PincodePage(rows.rows(), p, s, rows.total());
    }

    public List<RateCard> rateCards() {
        PartnerCaller caller = PartnerCaller.require();
        UUID companyId = caller.companyId();
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        List<TariffRateCard> own = cards.findByCustomer(companyId, caller.customerId(), null, TariffStatus.ACTIVE).stream()
                .filter(c -> c.covers(today)).toList();
        Map<UUID, String> zoneCode = new HashMap<>();
        Map<UUID, String> serviceCode = new HashMap<>();
        Map<UUID, String> packageCode = new HashMap<>();
        Lookups l = lookups(companyId);
        l.services.forEach(x -> serviceCode.put(x.getId(), x.getCode()));
        l.packages.forEach(x -> packageCode.put(x.getId(), x.getCode()));
        java.util.function.Function<UUID, String> zc = id -> id == null ? null : zoneCode.computeIfAbsent(id,
                k -> zones.findByIdWithinCompany(k, companyId).map(TariffZone::getCode).orElse(null));
        List<RateCard> out = new ArrayList<>();
        Map<UUID, String> placeName = new HashMap<>();
        for (TariffRateCard c : own) {
            Map<String, List<Slab>> lanes = new LinkedHashMap<>();
            Map<String, String[]> laneKey = new LinkedHashMap<>();
            List<TariffRateSlab> cardSlabs = slabs.findByCard(companyId, c.getId());
            if (placeNames != null) {
                placeName.putAll(placeNames.stateNames(cardSlabs.stream().map(TariffRateSlab::getToStateId).filter(java.util.Objects::nonNull).toList()));
                placeName.putAll(placeNames.districtNames(cardSlabs.stream().map(TariffRateSlab::getToDistrictId).filter(java.util.Objects::nonNull).toList()));
                placeName.putAll(placeNames.cityNames(cardSlabs.stream().map(TariffRateSlab::getToCityId).filter(java.util.Objects::nonNull).toList()));
            }
            for (TariffRateSlab s : cardSlabs.stream()
                    .sorted(Comparator.comparing((TariffRateSlab x) -> String.valueOf(zc.apply(x.getToZoneId())))
                            .thenComparing(x -> String.valueOf(serviceCode.get(x.getServiceTypeId())))
                            .thenComparing(TariffRateSlab::getWeightFromKg)).toList()) {
                String k = s.laneKey();
                laneKey.putIfAbsent(k, new String[]{zc.apply(s.getToZoneId()), serviceCode.get(s.getServiceTypeId()),
                        packageCode.get(s.getPackageTypeId()), placeName.get(s.getToStateId()), placeName.get(s.getToCityId()),
                        placeName.get(s.getToDistrictId())});
                lanes.computeIfAbsent(k, x -> new ArrayList<>()).add(new Slab(s.getWeightFromKg(), s.getWeightToKg(),
                        s.getRateType() == null ? null : s.getRateType().name(), s.getRate(), s.getStepKg()));
            }
            List<Lane> laneList = lanes.entrySet().stream().map(e -> {
                String[] k = laneKey.get(e.getKey());
                return new Lane(k[0], k[1], k[2], e.getValue(), k[3], k[4], k[5]);
            }).toList();
            List<ChargeRule> rules = chargeRules.findByCard(companyId, c.getId()).stream()
                    .map(r -> new ChargeRule(r.getChargeCode(), r.getChargeName(), r.getCalcMethod() == null ? null : r.getCalcMethod().name(),
                            r.getChargeValue(), r.getMinAmount(), r.getMaxAmount())).toList();
            out.add(new RateCard(c.getCode(), zc.apply(c.getFromZoneId()), c.getEffectiveFrom(), c.getEffectiveTo(), c.getGstPercent(),
                    c.getVolumetricDivisor(), laneList, rules));
        }
        return out;
    }

    /** The price of a booking, exactly: the booking is run and rolled back, so nothing is kept and no AWB is used. */
    public Charges quote(QuoteRequest q) {
        PartnerCaller caller = PartnerCaller.require();
        if (q == null) throw bad("Send the delivery pincode, service and weight.");
        BookRequest asBooking = new BookRequest("QUOTE", q.service(), q.packageType(), null,
                new Party("Quote", "9999999999", "Quote", q.deliveryPincode()),
                new Parcel(q.pieces(), q.weightKg(), q.lengthCm(), q.widthCm(), q.heightCm(),
                        q.declaredValue() == null ? BigDecimal.ONE : q.declaredValue(), null), null, null);
        TransactionTemplate t = new TransactionTemplate(txManager);
        t.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        return t.execute(status -> {
            status.setRollbackOnly();
            Prepared p = prepare(caller, asBooking, false);
            Shipment s = shipmentService.create(p.command);
            return charges(caller.companyId(), s);
        });
    }

    // ------------------------------------------------------------------ booking

    public Booked book(BookRequest r) {
        PartnerCaller caller = PartnerCaller.require();
        String orderNumber = orderNumber(r);
        Optional<Booked> already = existing(caller, orderNumber);
        if (already.isPresent()) return already.get();
        TransactionTemplate t = new TransactionTemplate(txManager);
        t.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        try {
            return t.execute(status -> {
                Prepared p = prepare(caller, r, true);
                Shipment s = shipmentService.create(p.command);
                PartnerOrder o = PartnerOrder.builder().customerId(caller.customerId()).orderNumber(orderNumber).shipmentId(s.getId()).build();
                o.setCompanyId(caller.companyId());
                orders.saveAndFlush(o);
                log.info("Partner API: {} booked order {} as {}", caller.keyName(), orderNumber, s.getShipmentNumber());
                return new Booked(s.getShipmentNumber(), orderNumber, true, partnerStatus.code(s), s.getCreatedAt(),
                        charges(caller.companyId(), s));
            });
        } catch (DataIntegrityViolationException race) {
            // The same order number sent twice at once: the other call booked it.
            return existing(caller, orderNumber).orElseThrow(() -> race);
        }
    }

    public List<BulkRow> bookBulk(List<BookRequest> rows) {
        PartnerCaller.require();
        if (rows == null || rows.isEmpty()) throw bad("Send at least one shipment.");
        if (rows.size() > MAX_BULK) throw bad("At most " + MAX_BULK + " shipments a call.");
        List<BulkRow> out = new ArrayList<>();
        for (int i = 0; i < rows.size(); i++) {
            BookRequest r = rows.get(i);
            try {
                Booked b = book(r);
                out.add(new BulkRow(i, b.orderNumber(), true, b.awb(), b.created(), null, b.charges()));
            } catch (RuntimeException e) {
                out.add(new BulkRow(i, r == null ? null : r.orderNumber(), false, null, false, message(e), null));
            }
        }
        return out;
    }

    private Optional<Booked> existing(PartnerCaller caller, String orderNumber) {
        return orders.findByOrderNumber(caller.companyId(), caller.customerId(), orderNumber)
                .flatMap(o -> shipmentRepository.findByIdWithinCompany(o.getShipmentId(), caller.companyId()))
                .map(s -> new Booked(s.getShipmentNumber(), orderNumber, false, partnerStatus.code(s), s.getCreatedAt(),
                        charges(caller.companyId(), s)));
    }

    private record Prepared(CreateShipmentCommand command) {
    }

    /** Checks the request and builds the booking. {@code takeAwb}: give it the next number of the customer's series. */
    private Prepared prepare(PartnerCaller caller, BookRequest r, boolean takeAwb) {
        UUID companyId = caller.companyId();
        Customer customer = customers.findActiveBusinessCustomer(companyId, caller.customerId())
                .orElseThrow(() -> new BusinessRuleException(ErrorCode.ACCESS_DENIED, "This account is not active. Contact OCCPL."));
        PartnerApiSettings settings = settingsRepository.findForCustomer(companyId, caller.customerId())
                .orElseThrow(() -> new BusinessRuleException(ErrorCode.ACCESS_DENIED, "API access is not set up. Contact OCCPL."));
        Branch hub = branchService.getById(settings.getBookingBranchId());
        if (r.consignee() == null) throw bad("consignee is required: name, phone, address, pincode.");
        if (r.parcel() == null) throw bad("parcel is required: at least weightKg.");
        Lookups l = lookups(companyId);
        ServiceType service = pick(l.services, r.service(), "service", null);
        PackageType pkg = pick(l.packages, r.packageType(), "packageType",
                l.packages.stream().filter(x -> !x.isDocumentType()).findFirst().orElse(l.packages.isEmpty() ? null : l.packages.get(0)));
        PaymentMode credit = l.payments.stream().filter(PaymentMode::isRequiresCreditAccount).findFirst()
                .orElseThrow(() -> new BusinessRuleException("No credit (TBB) payment mode is set up. Contact OCCPL."));

        Party c = r.consignee();
        String deliveryPincode = pincode(c.pincode(), "consignee.pincode");
        PincodeLocation location = pincodeService.location(deliveryPincode)
                .orElseThrow(() -> new BusinessRuleException(ErrorCode.VALIDATION_FAILED, "consignee.pincode " + deliveryPincode + " is not a known pincode."));
        if (!areas.allowed(companyId, caller.customerId(), deliveryPincode, location.cityId())) {
            throw new BusinessRuleException(ErrorCode.VALIDATION_FAILED,
                    "Pincode " + deliveryPincode + " is not in your serviceable area. Check /serviceability first.");
        }
        Party sender = r.sender();
        String senderName = or(sender == null ? null : sender.name(), customer.displayName());
        String senderPhone = phone(or(sender == null ? null : sender.phone(), customer.getMobile()), "sender.phone");
        String senderAddress = or(sender == null ? null : sender.address(), address(customer));
        String pickupPincode = pincode(or(sender == null ? null : sender.pincode(), hub.getPostalCode()), "sender.pincode");
        require(senderAddress, "sender.address");
        require(c.name(), "consignee.name");
        require(c.address(), "consignee.address");
        String consigneePhone = phone(c.phone(), "consignee.phone");

        Parcel parcel = r.parcel();
        int pieces = parcel.pieces() == null ? 1 : parcel.pieces();
        if (pieces < 1 || pieces > 999) throw bad("parcel.pieces must be 1 to 999.");
        BigDecimal weight = positive(parcel.weightKg(), "parcel.weightKg", true);
        BigDecimal length = positive(parcel.lengthCm(), "parcel.lengthCm", false);
        BigDecimal width = positive(parcel.widthCm(), "parcel.widthCm", false);
        BigDecimal height = positive(parcel.heightCm(), "parcel.heightCm", false);
        BigDecimal declared = positive(parcel.declaredValue(), "parcel.declaredValue", true);
        Invoice inv = r.invoice();
        BigDecimal invoiceValue = inv == null ? null : positive(inv.value(), "invoice.value", false);
        EwayBillDataCommand eway = inv == null ? null : new EwayBillDataCommand(trim(inv.ewayBillNumber()), trim(inv.number()), inv.date(),
                invoiceValue, null, null, null, null, null, null, null, null, null, null, trim(inv.consignorGstin()), trim(inv.consigneeGstin()));
        String description = or(parcel.description(), pkg.isDocumentType() ? "Document" : "Parcel");
        List<ShipmentItemCommand> items = List.of(new ShipmentItemCommand(description, pieces, weight, length, width, height,
                declared, null, null));
        String remarks = String.join(" · ", java.util.stream.Stream.of("API order " + r.orderNumber(), trim(r.remarks()))
                .filter(Objects::nonNull).toList());
        String awb = takeAwb ? nextAwb(settings) : null;

        CreateShipmentCommand cmd = new CreateShipmentCommand(
                hub.getId(), awb, pickupPincode, deliveryPincode,
                senderName.trim(), senderAddress.trim(), senderPhone, c.name().trim(), c.address().trim(), consigneePhone,
                service.getId(), pkg.getId(), credit.getId(), pkg.isDocumentType() ? ShipmentType.DOCUMENT : ShipmentType.NON_DOCUMENT,
                null, declared, pieces, remarks.length() > 500 ? remarks.substring(0, 500) : remarks, null, null, null, items, weight,
                null, null, null, false, null, null, invoiceValue, eway, null, null, false, null, null, null, false,
                DeliveryType.DOOR, null, null, null, customer.getId(), null, null, null, List.of())
                .bookedVia(com.courier.modules.shipment.domain.BookedVia.PARTNER_API);
        return new Prepared(cmd);
    }

    /**
     * The next AWB of the customer's series, taken under a row lock in the booking's transaction (rolled back with it).
     * Plain SQL on purpose: the settings entity was already read (unlocked) for this request, so a locking JPA query would
     * hand back that same stale copy and the write would fail on its version whenever two bookings overlap.
     */
    private String nextAwb(PartnerApiSettings settings) {
        String id = settings.getId().toString().replace("-", "");
        Object[] row = (Object[]) em.createNativeQuery(
                        "SELECT awb_next, awb_prefix FROM partner_api_settings WHERE id = UNHEX(:id) FOR UPDATE")
                .setParameter("id", id).getSingleResult();
        long n = ((Number) row[0]).longValue();
        String prefix = (String) row[1];
        for (int guard = 0; guard < 1000; guard++, n++) {
            String awb = awbOf(prefix, n);
            if (!shipmentRepository.existsByCompanyIdAndShipmentNumber(settings.getCompanyId(), awb)) {
                // version + 1 so an admin save made from an older read of the settings cannot put the counter back.
                em.createNativeQuery("UPDATE partner_api_settings SET awb_next = :next, version = version + 1 WHERE id = UNHEX(:id)")
                        .setParameter("next", n + 1).setParameter("id", id).executeUpdate();
                return awb;
            }
        }
        throw new BusinessRuleException("Could not take a free AWB number. Contact OCCPL.");
    }

    static String awbOf(String prefix, long serial) {
        return prefix + "-" + String.format(Locale.ROOT, "%06d", serial);
    }

    // ------------------------------------------------------------------ tracking

    public ShipmentView shipment(String awb) {
        PartnerCaller caller = PartnerCaller.require();
        return view(caller, own(caller, awb));
    }

    public ShipmentView byOrder(String orderNumber) {
        PartnerCaller caller = PartnerCaller.require();
        PartnerOrder o = orders.findByOrderNumber(caller.companyId(), caller.customerId(), orderNumber == null ? "" : orderNumber.trim())
                .orElseThrow(() -> new ResourceNotFoundException("Order", orderNumber));
        Shipment s = shipmentRepository.findByIdWithinCompany(o.getShipmentId(), caller.companyId())
                .orElseThrow(() -> new ResourceNotFoundException("Order", orderNumber));
        return view(caller, s);
    }

    public ShipmentView cancel(String awb, String reason) {
        PartnerCaller caller = PartnerCaller.require();
        Shipment s = own(caller, awb);
        String why = reason == null || reason.isBlank() ? "Cancelled by " + caller.keyName() + " (API)" : reason.trim();
        TransactionTemplate t = new TransactionTemplate(txManager);
        Shipment done = t.execute(status -> shipmentService.cancelFromPortal(s.getId(), why));
        return view(caller, done);
    }

    public Pod pod(String awb) {
        PartnerCaller caller = PartnerCaller.require();
        return partnerStatus.pod(own(caller, awb), Duration.ofDays(7));
    }

    public byte[] label(String awb) {
        PartnerCaller caller = PartnerCaller.require();
        Shipment s = own(caller, awb);
        Customer customer = customers.findActiveBusinessCustomer(caller.companyId(), caller.customerId()).orElse(null);
        return PartnerLabelPdf.render(s, customer == null ? null : customer.displayName(),
                partnerStatus.serviceName(s), orders.findByShipment(s.getId()).map(PartnerOrder::getOrderNumber).orElse(null));
    }

    /** The shipment by AWB, only when it belongs to this customer (any other number reads as not found). */
    private Shipment own(PartnerCaller caller, String awb) {
        String number = awb == null ? "" : awb.trim();
        return shipmentRepository.findByCompanyIdAndShipmentNumber(caller.companyId(), number)
                .filter(s -> caller.customerId().equals(s.getBusinessCustomerId()))
                .orElseThrow(() -> new ResourceNotFoundException("Shipment", number));
    }

    private ShipmentView view(PartnerCaller caller, Shipment s) {
        List<TrackingEvent> events = new ArrayList<>();
        for (ShipmentStatusHistory h : shipmentService.getHistory(s.getId())) {
            PartnerStatus.Event e = partnerStatus.event(h.getStatus(), h.getPreviousStatus(), h.getRemarks(), s.isRto());
            if (e == null) continue;
            events.add(new TrackingEvent(e.code(), e.description(), h.getChangedAt(), partnerStatus.location(h.getBranchId())));
        }
        Pod pod = "DELIVERED".equals(s.getStatus().name()) ? partnerStatus.pod(s, Duration.ofDays(7)) : null;
        String order = orders.findByShipment(s.getId()).map(PartnerOrder::getOrderNumber).orElse(null);
        String code = partnerStatus.code(s);
        return new ShipmentView(s.getShipmentNumber(), order, code, PartnerStatus.describe(code), s.getCreatedAt(),
                s.getReceiverName(), s.getDeliveryPincode(), s.getToCity(), s.getNumberOfPackages(), s.getActualWeight(),
                charges(caller.companyId(), s), events, pod);
    }

    private Charges charges(UUID companyId, Shipment s) {
        ShipmentCharge c = chargeRepository.findByShipmentIdWithinCompany(s.getId(), companyId).orElse(null);
        if (c == null) return null;
        BigDecimal other = nz(c.getOtherCharges()).add(nz(c.getApplicableCharges())).add(nz(c.getHandlingCharge()))
                .add(nz(c.getDoorDeliveryCharge())).add(nz(c.getAppointmentDeliveryCharge())).add(nz(c.getCodCharge()));
        return new Charges(money(c.getFreight()), money(c.getFuelCharge()), money(c.getOdaCharge()), money(c.getInsuranceCharge()),
                money(other), money(c.getGstAmount()), money(c.getRoundOff()), money(c.getNetAmount()), s.getChargeableWeight());
    }

    // ------------------------------------------------------------------ helpers

    private static final class Lookups {
        List<ServiceType> services;
        List<PackageType> packages;
        List<PaymentMode> payments;
    }

    private Lookups lookups(UUID companyId) {
        MasterDataCriteria mine = MasterDataCriteria.none().withCompanyId(companyId);
        Lookups l = new Lookups();
        l.services = active(serviceTypes.findAll(MasterDataSpecifications.matching(mine)));
        l.packages = active(packageTypes.findAll(MasterDataSpecifications.matching(mine)));
        l.payments = active(paymentModes.findAll(MasterDataSpecifications.matching(mine)));
        return l;
    }

    private static <E extends MasterDataEntity> List<E> active(List<E> list) {
        return list.stream().filter(e -> e.getStatus() == MasterStatus.ACTIVE)
                .sorted(Comparator.comparing(e -> e.getDisplayOrder() == null ? 0 : e.getDisplayOrder())).toList();
    }

    private static <E extends MasterDataEntity> E pick(List<E> list, String value, String field, E fallback) {
        if (value == null || value.isBlank()) {
            if (fallback == null) throw bad(field + " is required. See /serviceability for the codes.");
            return fallback;
        }
        String v = norm(value);
        for (E e : list) if (norm(e.getCode()).equals(v) || norm(e.getName()).equals(v)) return e;
        throw bad(field + " \"" + value + "\" is not one of: "
                + String.join(", ", list.stream().map(MasterDataEntity::getCode).toList()) + ".");
    }

    private static String orderNumber(BookRequest r) {
        if (r == null) throw bad("Send the shipment.");
        String o = r.orderNumber() == null ? "" : r.orderNumber().trim();
        if (o.isEmpty()) throw bad("orderNumber is required: your own order number (it makes a retry safe).");
        if (o.length() > 60 || !o.matches("[A-Za-z0-9._/#-]+")) {
            throw bad("orderNumber: up to 60 letters, digits and . _ / # -");
        }
        return o;
    }

    static String pincode(String v, String field) {
        String p = v == null ? "" : v.replaceAll("\\s", "");
        if (!p.matches("[1-9][0-9]{5}")) throw bad(field + " must be 6 digits.");
        return p;
    }

    static String phone(String v, String field) {
        String m = v == null ? "" : v.replaceAll("[\\s-]", "");
        if (m.startsWith("+91")) m = m.substring(3);
        if (m.length() == 11 && m.startsWith("0")) m = m.substring(1);
        if (!m.matches("[6-9][0-9]{9}")) throw bad(field + " must be a 10-digit mobile number.");
        return m;
    }

    private static BigDecimal positive(BigDecimal v, String field, boolean required) {
        if (v == null) {
            if (required) throw bad(field + " is required.");
            return null;
        }
        if (v.signum() <= 0) throw bad(field + " must be more than 0.");
        return v;
    }

    private static void require(String v, String field) {
        if (v == null || v.isBlank()) throw bad(field + " is required.");
    }

    private static String address(Customer c) {
        return java.util.stream.Stream.of(c.getBillingAddressLine1(), c.getBillingAddressLine2(), c.getBillingCity())
                .filter(s -> s != null && !s.isBlank()).map(String::trim).reduce((x, y) -> x + ", " + y).orElse(null);
    }

    private static String or(String a, String b) {
        return a != null && !a.isBlank() ? a.trim() : b;
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String norm(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    private static BigDecimal nz(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static BigDecimal money(BigDecimal v) {
        return nz(v).setScale(2, RoundingMode.HALF_UP);
    }

    static BusinessRuleException bad(String message) {
        return new BusinessRuleException(ErrorCode.VALIDATION_FAILED, message);
    }

    private static String message(RuntimeException e) {
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }
}
