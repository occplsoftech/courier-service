package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.domain.Company;
import com.courier.modules.company.domain.CompanyRepository;
import com.courier.modules.master.application.PincodeGeography;
import com.courier.modules.partnerapplication.domain.AreaType;
import com.courier.modules.partnerapplication.domain.ClientService;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryAction;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationKind;
import com.courier.modules.partnerapplication.domain.PartnerApplicationOtp;
import com.courier.modules.partnerapplication.domain.PartnerApplicationOtpRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincode;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincodeRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import com.courier.modules.partnerapplication.domain.PartnerService;
import com.courier.modules.partnerapplication.domain.RiderVehicle;
import com.courier.modules.partnerapplication.domain.WorkType;
import com.courier.modules.tariff.application.PublicRateService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.domain.TimeOrderedUuid;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/**
 * The public side of "Join with us": send a one-time code to the applicant's mobile, then take the application once
 * the code is right. No login; everything lands under the one company the website belongs to
 * ({@code app.partner-applications.company-code}, default the website's rate-calculator company).
 *
 * <p>Codes: 6 digits, BCrypt-hashed, valid 10 minutes, 5 tries, at most one a minute and five an hour per mobile (the
 * same rules as KYC). Per caller address: 10 codes and 5 submissions an hour. A mobile that already has an open
 * application gets its reference number back instead of a second application.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PublicPartnerApplicationService {

    static final Duration CODE_TTL = Duration.ofMinutes(10);
    private static final Duration RESEND_GAP = Duration.ofMinutes(1);
    private static final int MAX_SENDS_PER_HOUR = 5;
    private static final int MAX_ATTEMPTS = 5;
    private static final int MAX_PINCODES = 50;
    private static final int MAX_RIDER_PINCODES = 20;
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern GST = Pattern.compile("^[0-9]{2}[A-Za-z0-9]{13}$");
    /** Google Maps only: staff open this link, so it must not lead anywhere else. */
    private static final Pattern MAP_LINK = Pattern.compile("^https://(?:maps\\.app\\.goo\\.gl/|goo\\.gl/maps/|maps\\.google\\.(?:com|co\\.in)/"
            + "|(?:www\\.)?google\\.(?:com|co\\.in)/maps[/?])[^\\s\"'<>]{0,440}$");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String UNAVAILABLE = "Online applications are not available right now. Please call 93711 21219.";

    private final CompanyRepository companies;
    private final PartnerApplicationRepository applications;
    private final PartnerApplicationPincodeRepository pincodes;
    private final PartnerApplicationHistoryRepository history;
    private final PartnerApplicationOtpRepository otps;
    private final PasswordEncoder encoder;
    private final PartnerApplicationNotifier notifier;
    private final PartnerApplicationLimiter limiter;
    private final PublicRateService places;

    @Value("${app.partner-applications.company-code:${app.public-rates.company-code:}}")
    private String companyCode;

    /** Writes each code to the log as well: development servers without SMS only. */
    @Value("${app.partner-applications.log-codes:${app.kyc.log-codes:false}}")
    private boolean logCodes;

    /**
     * A serviceable PIN code. {@code firstCutoff} / {@code secondCutoff}: the day's two cut-offs there, for every service.
     * The first is required with {@link PartnerService#DOCUMENT} (Premium / Document); otherwise both are optional.
     */
    public record PincodeEntry(String pincode, Set<PartnerService> services, LocalTime firstCutoff, LocalTime secondCutoff) {
        public PincodeEntry(String pincode, Set<PartnerService> services) {
            this(pincode, services, null, null);
        }
    }

    /** Office, vehicles and staff. Counts of vehicles only when {@code hasVehicles}, the area only when {@code hasOffice}. */
    public record Capacity(Boolean hasOffice, Integer officeAreaSqft, Boolean hasVehicles, Integer twoWheelers,
                           Integer threeWheelers, Integer fourWheelers, Integer staffCount) {
    }

    public record SubmitCommand(String mobile, String code, FranchiseType franchiseType, String ownerName, String firmName,
                                String whatsapp, String email, String officePincode, String officeAddress,
                                String businessExperience, Boolean logisticsExperience, String monthlyTurnover,
                                String annualIncome, String gstNumber, String udyamNumber, Capacity capacity,
                                List<PincodeEntry> pincodes, String reason, boolean consent, String honeypot, Market market) {
    }

    /** The area and the business there. Every answer is optional: an older copy of the form does not ask. */
    public record Market(AreaType areaType, String industryServed, String nearestAirport, Integer airportDistanceKm,
                         String existingTieUps, Integer shipmentsPerDay, String keyShippers, String mapLink, String leadSource) {
        static final Market NONE = new Market(null, null, null, null, null, null, null, null, null);
    }

    /** What every form asks: who is applying, where they are, and their consent. */
    public record Contact(String name, String mobile, String whatsapp, String email, String pincode, String address,
                          String leadSource, String message, boolean consent, String honeypot) {
    }

    /** The delivery partner form. {@code adult}: they say they are 18 or older. */
    public record RiderCommand(Contact contact, boolean adult, RiderVehicle vehicle, Boolean drivingLicence,
                               Boolean smartphone, WorkType workType, String experience, String canStart,
                               List<String> pincodes) {
    }

    /** The business client form. The contact is the person to call; its address is where we would pick up. */
    public record ClientCommand(Contact contact, String company, String designation, String gstNumber, String goodsType,
                                String usualWeight, Integer shipmentsPerDay, Set<ClientService> services, String shipsTo,
                                String currentCourier) {
    }

    public record Submitted(String referenceNo, boolean alreadyApplied) {
    }

    // ------------------------------------------------------------------ one-time code

    /** Sends a code to {@code mobile}; returns how long it is valid, in seconds. */
    @Transactional
    public long sendCode(String mobile, String clientIp) {
        String m = mobile(mobile);
        limiter.check("partner-otp " + clientIp, 10, Duration.ofHours(1));
        UUID companyId = companyId();
        return CompanyContext.runAs(companyId, () -> {
            Instant now = Instant.now();
            List<PartnerApplicationOtp> lastHour = otps.findRecent(companyId, m, now.minus(Duration.ofHours(1)));
            if (!lastHour.isEmpty() && lastHour.get(0).getCreatedAt() != null
                    && lastHour.get(0).getCreatedAt().isAfter(now.minus(RESEND_GAP))) {
                throw new BusinessRuleException("A code was just sent. Wait a minute before asking for another.");
            }
            if (lastHour.size() >= MAX_SENDS_PER_HOUR) {
                throw new BusinessRuleException("Too many codes asked for. Try again in an hour.");
            }
            String code = String.format("%06d", RANDOM.nextInt(1_000_000));
            PartnerApplicationOtp otp = new PartnerApplicationOtp();
            otp.setCompanyId(companyId);
            otp.setMobile(m);
            otp.setCodeHash(encoder.encode(code));
            otp.setExpiresAt(now.plus(CODE_TTL));
            otps.save(otp);
            boolean sent = notifier.sendCode(companyId, m, code);
            if (logCodes) {
                log.info("[DEV PARTNER APPLICATION CODE] {} -> {}", m, code);
            }
            if (!sent && !logCodes) {
                throw new BusinessRuleException(ErrorCode.SERVICE_UNAVAILABLE,
                        "We could not send a code right now. Please try again later or call 93711 21219.");
            }
            return CODE_TTL.toSeconds();
        });
    }

    // ------------------------------------------------------------------ submit

    @Transactional(noRollbackFor = BusinessRuleException.class)
    public Submitted submit(SubmitCommand c, String clientIp) {
        allow(c.honeypot(), clientIp);
        String m = mobile(c.mobile());
        validate(c);
        UUID companyId = companyId();
        return CompanyContext.runAs(companyId, () -> {
            // The website no longer asks for a code; one is still checked when given (mobile then marked verified).
            Instant verifiedAt = c.code() == null || c.code().isBlank() ? null : consumeCode(companyId, m, c.code());

            Optional<PartnerApplication> open = open(companyId, m, PartnerApplicationKind.FRANCHISE);
            if (open.isPresent()) {
                return new Submitted(open.get().getReferenceNo(), true);
            }

            PartnerApplication a = new PartnerApplication();
            a.setCompanyId(companyId);
            a.setReferenceNo(nextReference(companyId, PartnerApplicationKind.FRANCHISE));
            a.setKind(PartnerApplicationKind.FRANCHISE);
            a.setStatus(PartnerApplicationStatus.NEW);
            a.setFranchiseType(c.franchiseType());
            a.setOwnerName(text(c.ownerName(), 150));
            a.setFirmName(text(c.firmName(), 150));
            a.setMobile(m);
            a.setWhatsapp(c.whatsapp() == null || c.whatsapp().isBlank() ? null : mobile(c.whatsapp()));
            a.setEmail(text(c.email(), 255));
            office(a, c.officePincode());
            a.setOfficeAddress(text(c.officeAddress(), 500));
            a.setBusinessExperience(text(c.businessExperience(), 40));
            a.setLogisticsExperience(c.logisticsExperience());
            a.setMonthlyTurnover(text(c.monthlyTurnover(), 40));
            a.setAnnualIncome(text(c.annualIncome(), 40));
            a.setGstNumber(upper(c.gstNumber(), 15));
            a.setUdyamNumber(upper(c.udyamNumber(), 30));
            Capacity cap = c.capacity();
            a.setHasOffice(cap.hasOffice());
            a.setOfficeAreaSqft(Boolean.TRUE.equals(cap.hasOffice()) ? cap.officeAreaSqft() : null);
            a.setHasVehicles(cap.hasVehicles());
            boolean vehicles = Boolean.TRUE.equals(cap.hasVehicles());
            a.setTwoWheelers(vehicles ? zeroIfNull(cap.twoWheelers()) : null);
            a.setThreeWheelers(vehicles ? zeroIfNull(cap.threeWheelers()) : null);
            a.setFourWheelers(vehicles ? zeroIfNull(cap.fourWheelers()) : null);
            a.setStaffCount(cap.staffCount());
            a.setReason(text(c.reason(), 2000));
            Market k = c.market() == null ? Market.NONE : c.market();
            a.setAreaType(k.areaType());
            a.setIndustryServed(text(k.industryServed(), 150));
            a.setNearestAirport(text(k.nearestAirport(), 100));
            a.setAirportDistanceKm(k.airportDistanceKm());
            a.setExistingTieUps(text(k.existingTieUps(), 500));
            a.setShipmentsPerDay(k.shipmentsPerDay());
            a.setKeyShippers(text(k.keyShippers(), 500));
            a.setMapLink(text(k.mapLink(), 500));
            a.setLeadSource(text(k.leadSource(), 40));
            a.setMobileVerifiedAt(verifiedAt);
            a.setConsentAt(Instant.now());
            a.setSourceIp(clientIp);
            PartnerApplication saved = applications.save(a);

            for (PincodeEntry e : c.pincodes()) {
                PartnerApplicationPincode p = new PartnerApplicationPincode();
                p.setCompanyId(companyId);
                p.setApplicationId(saved.getId());
                pincode(p, e.pincode());
                p.services(e.services());
                p.setFirstCutoffTime(e.firstCutoff());
                p.setSecondCutoffTime(e.secondCutoff());
                pincodes.save(p);
            }

            submittedFromWebsite(saved);
            log.info("Partner application {} received ({}, {} pincodes)", saved.getReferenceNo(), c.franchiseType(),
                    c.pincodes().size());
            notifier.submitted(companyId, saved);
            return new Submitted(saved.getReferenceNo(), false);
        });
    }

    // ------------------------------------------------------------------ delivery partners and business clients

    @Transactional
    public Submitted submitRider(RiderCommand c, String clientIp) {
        Contact who = c.contact();
        allow(who.honeypot(), clientIp);
        String m = mobile(who.mobile());
        validate(who, "Enter your name.", "Enter your 6-digit home PIN code.", "Enter your home address.");
        if (!c.adult()) {
            throw new BusinessRuleException("A delivery partner must be 18 or older.");
        }
        if (c.vehicle() == null) {
            throw new BusinessRuleException("Choose your vehicle.");
        }
        if (c.drivingLicence() == null) {
            throw new BusinessRuleException("Tell us whether you have a driving licence.");
        }
        if (c.vehicle().needsLicence() && !c.drivingLicence()) {
            throw new BusinessRuleException("You need a driving licence to deliver with this vehicle.");
        }
        if (c.smartphone() == null) {
            throw new BusinessRuleException("Tell us whether you have an Android phone.");
        }
        if (c.workType() == null) {
            throw new BusinessRuleException("Choose full time or part time.");
        }
        List<String> pins = c.pincodes() == null ? List.of()
                : c.pincodes().stream().map(p -> p == null ? "" : p.trim()).distinct().toList();
        if (pins.isEmpty()) {
            throw new BusinessRuleException("Add at least one PIN code where you want to work.");
        }
        if (pins.size() > MAX_RIDER_PINCODES) {
            throw new BusinessRuleException("Add at most " + MAX_RIDER_PINCODES + " PIN codes.");
        }
        if (!pins.stream().allMatch(PublicPartnerApplicationService::pincode)) {
            throw new BusinessRuleException("Every PIN code must have 6 digits.");
        }
        return receive(PartnerApplicationKind.RIDER, who, m, clientIp, a -> {
            a.setVehicleType(c.vehicle());
            a.setHasDrivingLicence(c.drivingLicence());
            a.setHasSmartphone(c.smartphone());
            a.setWorkType(c.workType());
            a.setBusinessExperience(text(c.experience(), 40));
            a.setCanStart(text(c.canStart(), 40));
        }, pins);
    }

    @Transactional
    public Submitted submitClient(ClientCommand c, String clientIp) {
        Contact who = c.contact();
        allow(who.honeypot(), clientIp);
        String m = mobile(who.mobile());
        if (c.company() == null || c.company().isBlank()) {
            throw new BusinessRuleException("Enter your company's name.");
        }
        validate(who, "Enter the contact person's name.", "Enter the 6-digit pickup PIN code.", "Enter the pickup address.");
        if (who.email() == null || who.email().isBlank()) {
            throw new BusinessRuleException("Enter your e-mail address.");
        }
        if (c.gstNumber() != null && !c.gstNumber().isBlank() && !GST.matcher(c.gstNumber().trim()).matches()) {
            throw new BusinessRuleException("A GST number has 15 characters, e.g. 27ABCDE1234F1Z5.");
        }
        if (c.goodsType() == null || c.goodsType().isBlank()) {
            throw new BusinessRuleException("Tell us what you ship.");
        }
        if (c.shipmentsPerDay() == null || c.shipmentsPerDay() < 0 || c.shipmentsPerDay() > 1_000_000) {
            throw new BusinessRuleException("Enter the shipments you send per day (0 if you do not know).");
        }
        if (c.services() == null || c.services().isEmpty()) {
            throw new BusinessRuleException("Choose at least one service you need.");
        }
        return receive(PartnerApplicationKind.BUSINESS_CLIENT, who, m, clientIp, a -> {
            a.setFirmName(text(c.company(), 150));
            a.setDesignation(text(c.designation(), 100));
            a.setGstNumber(upper(c.gstNumber(), 15));
            a.setGoodsType(text(c.goodsType(), 200));
            a.setUsualWeight(text(c.usualWeight(), 40));
            a.setShipmentsPerDay(c.shipmentsPerDay());
            a.clientServices(c.services());
            a.setShipsTo(text(c.shipsTo(), 40));
            a.setExistingTieUps(text(c.currentCourier(), 500));
        }, List.of());
    }

    /** Saves a checked application, unless this mobile already has an open one of the same kind. */
    private Submitted receive(PartnerApplicationKind kind, Contact who, String mobile, String clientIp,
                              Consumer<PartnerApplication> answers, List<String> pins) {
        UUID companyId = companyId();
        return CompanyContext.runAs(companyId, () -> {
            Optional<PartnerApplication> open = open(companyId, mobile, kind);
            if (open.isPresent()) {
                return new Submitted(open.get().getReferenceNo(), true);
            }
            PartnerApplication a = new PartnerApplication();
            a.setCompanyId(companyId);
            a.setKind(kind);
            a.setReferenceNo(nextReference(companyId, kind));
            a.setStatus(PartnerApplicationStatus.NEW);
            a.setOwnerName(text(who.name(), 150));
            a.setMobile(mobile);
            a.setWhatsapp(who.whatsapp() == null || who.whatsapp().isBlank() ? null : mobile(who.whatsapp()));
            a.setEmail(text(who.email(), 255));
            office(a, who.pincode());
            a.setOfficeAddress(text(who.address(), 500));
            a.setLeadSource(text(who.leadSource(), 40));
            a.setReason(text(who.message(), 2000));
            a.setConsentAt(Instant.now());
            a.setSourceIp(clientIp);
            answers.accept(a);
            PartnerApplication saved = applications.save(a);
            for (String pin : pins) {
                PartnerApplicationPincode p = new PartnerApplicationPincode();
                p.setCompanyId(companyId);
                p.setApplicationId(saved.getId());
                pincode(p, pin);
                p.services(Set.of());
                pincodes.save(p);
            }
            submittedFromWebsite(saved);
            log.info("Partner application {} received ({})", saved.getReferenceNo(), kind);
            notifier.submitted(companyId, saved);
            return new Submitted(saved.getReferenceNo(), false);
        });
    }

    private static void validate(Contact who, String noName, String badPincode, String noAddress) {
        if (!who.consent()) {
            throw new BusinessRuleException("Please confirm the declaration.");
        }
        if (who.name() == null || who.name().isBlank()) {
            throw new BusinessRuleException(noName);
        }
        if (who.email() != null && !who.email().isBlank() && !EMAIL.matcher(who.email().trim()).matches()) {
            throw new BusinessRuleException("Enter a valid e-mail address.");
        }
        if (!pincode(who.pincode())) {
            throw new BusinessRuleException(badPincode);
        }
        if (who.address() == null || who.address().isBlank()) {
            throw new BusinessRuleException(noAddress);
        }
    }

    // ------------------------------------------------------------------ shared by the three forms

    /** At most five submissions an hour per address, whichever form; a filled honeypot field is a bot. */
    private void allow(String honeypot, String clientIp) {
        limiter.check("partner-submit " + clientIp, 5, Duration.ofHours(1));
        if (honeypot != null && !honeypot.isBlank()) {
            log.info("Partner application from {} dropped: honeypot field filled", clientIp);
            throw new BusinessRuleException("Your application could not be accepted. Please call 93711 21219.");
        }
    }

    /** This mobile's application of this kind that is still being worked; a rider may also apply for a franchise. */
    private Optional<PartnerApplication> open(UUID companyId, String mobile, PartnerApplicationKind kind) {
        return applications.findByMobile(companyId, mobile).stream()
                .filter(a -> a.getKind() == kind && a.getStatus().isOpen()).findFirst();
    }

    private void office(PartnerApplication a, String pincode) {
        a.setOfficePincode(pincode.trim());
        place(a.getOfficePincode()).ifPresent(g -> {
            a.setOfficeArea(g.areaName());
            a.setOfficeCity(g.cityName());
            a.setOfficeDistrict(g.districtName());
            a.setOfficeState(g.stateName());
            a.setOfficeTaluka(g.cityName());
            a.setOfficeZone(g.regionalZoneName());
        });
    }

    private void pincode(PartnerApplicationPincode p, String pincode) {
        p.setPincode(pincode.trim());
        place(p.getPincode()).ifPresent(g -> {
            p.setArea(g.areaName());
            p.setDistrict(g.districtName());
            p.setState(g.stateName());
            p.setTaluka(g.cityName());
            p.setZone(g.regionalZoneName());
        });
    }

    private void submittedFromWebsite(PartnerApplication a) {
        PartnerApplicationHistory h = new PartnerApplicationHistory();
        h.setCompanyId(a.getCompanyId());
        h.setApplicationId(a.getId());
        h.setAction(PartnerApplicationHistoryAction.SUBMITTED);
        h.setToStatus(PartnerApplicationStatus.NEW);
        h.setNote("Submitted from the website");
        history.save(h);
    }

    private Instant consumeCode(UUID companyId, String mobile, String code) {
        Instant now = Instant.now();
        PartnerApplicationOtp otp = otps.findRecent(companyId, mobile, now.minus(CODE_TTL)).stream()
                .filter(o -> o.getConsumedAt() == null && o.getExpiresAt().isAfter(now))
                .findFirst()
                .orElseThrow(() -> new BusinessRuleException("The code has expired. Ask for a new one."));
        if (otp.getAttempts() >= MAX_ATTEMPTS) {
            throw new BusinessRuleException("Too many wrong codes. Ask for a new one.");
        }
        String typed = code == null ? "" : code.trim();
        if (!typed.matches("^[0-9]{6}$") || !encoder.matches(typed, otp.getCodeHash())) {
            otp.setAttempts(otp.getAttempts() + 1);
            otps.save(otp);
            throw new BusinessRuleException("That code is not right. Check it and try again.");
        }
        otp.setConsumedAt(now);
        otps.save(otp);
        return now;
    }

    private static void validate(SubmitCommand c) {
        if (!c.consent()) {
            throw new BusinessRuleException("Please confirm the declaration.");
        }
        if (c.franchiseType() == null) {
            throw new BusinessRuleException("Choose a franchise type.");
        }
        if (c.ownerName() == null || c.ownerName().isBlank()) {
            throw new BusinessRuleException("Enter the applicant's name.");
        }
        if (!pincode(c.officePincode())) {
            throw new BusinessRuleException("Enter a valid 6-digit office PIN code.");
        }
        if (c.officeAddress() == null || c.officeAddress().isBlank()) {
            throw new BusinessRuleException("Enter the full office address.");
        }
        if (c.email() != null && !c.email().isBlank() && !EMAIL.matcher(c.email().trim()).matches()) {
            throw new BusinessRuleException("Enter a valid e-mail address.");
        }
        Capacity cap = c.capacity();
        if (cap == null || cap.hasOffice() == null) {
            throw new BusinessRuleException("Tell us whether you have an office.");
        }
        if (cap.hasOffice() && (cap.officeAreaSqft() == null || cap.officeAreaSqft() < 1 || cap.officeAreaSqft() > 1_000_000)) {
            throw new BusinessRuleException("Enter the office area in square feet.");
        }
        if (cap.hasVehicles() == null) {
            throw new BusinessRuleException("Tell us whether you have vehicles.");
        }
        if (cap.hasVehicles()) {
            for (Integer n : new Integer[]{cap.twoWheelers(), cap.threeWheelers(), cap.fourWheelers()}) {
                if (n != null && (n < 0 || n > 9999)) {
                    throw new BusinessRuleException("Enter each number of vehicles from 0 to 9999.");
                }
            }
            if (zeroIfNull(cap.twoWheelers()) + zeroIfNull(cap.threeWheelers()) + zeroIfNull(cap.fourWheelers()) == 0) {
                throw new BusinessRuleException("Enter how many 2-, 3- or 4-wheelers you have.");
            }
        }
        if (cap.staffCount() == null || cap.staffCount() < 0 || cap.staffCount() > 99_999) {
            throw new BusinessRuleException("Enter the number of staff you have now (0 if none).");
        }
        if (c.reason() == null || c.reason().isBlank()) {
            throw new BusinessRuleException("Tell us why you have chosen OCCPL Logistics and this franchise type.");
        }
        Market k = c.market() == null ? Market.NONE : c.market();
        if (k.airportDistanceKm() != null && (k.airportDistanceKm() < 0 || k.airportDistanceKm() > 2_000)) {
            throw new BusinessRuleException("Enter the distance to the airport from 0 to 2000 km.");
        }
        if (k.shipmentsPerDay() != null && (k.shipmentsPerDay() < 0 || k.shipmentsPerDay() > 1_000_000)) {
            throw new BusinessRuleException("Enter the expected shipments per day (0 if you do not know).");
        }
        if (k.mapLink() != null && !k.mapLink().isBlank() && !MAP_LINK.matcher(k.mapLink().trim()).matches()) {
            throw new BusinessRuleException("Paste a Google Maps link, or leave the map location empty.");
        }
        List<PincodeEntry> list = c.pincodes() == null ? List.of() : c.pincodes();
        if (list.isEmpty()) {
            throw new BusinessRuleException("Add at least one serviceable PIN code.");
        }
        if (list.size() > MAX_PINCODES) {
            throw new BusinessRuleException("Add at most " + MAX_PINCODES + " PIN codes. Our team can add more later.");
        }
        Set<String> seen = new HashSet<>();
        for (PincodeEntry e : list) {
            if (e == null || !pincode(e.pincode())) {
                throw new BusinessRuleException("Every serviceable PIN code must have 6 digits.");
            }
            if (!seen.add(e.pincode().trim())) {
                throw new BusinessRuleException("PIN code " + e.pincode().trim() + " is listed twice.");
            }
            if (e.services() == null || e.services().isEmpty()) {
                throw new BusinessRuleException("Choose at least one service for PIN code " + e.pincode().trim() + ".");
            }
            if (e.firstCutoff() == null && (e.secondCutoff() != null || e.services().contains(PartnerService.DOCUMENT))) {
                throw new BusinessRuleException("Enter the first cut-off time for PIN code " + e.pincode().trim() + ".");
            }
            if (e.secondCutoff() != null && !e.secondCutoff().isAfter(e.firstCutoff())) {
                throw new BusinessRuleException("For PIN code " + e.pincode().trim()
                        + ", the second cut-off must be later than the first.");
            }
        }
    }

    private Optional<PincodeGeography> place(String pincode) {
        try {
            return places.place(pincode);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private String nextReference(UUID companyId, PartnerApplicationKind kind) {
        applications.advanceSequence(TimeOrderedUuid.toBytes(companyId));
        return "%s-%06d".formatted(kind.prefix(), applications.sequenceValue());
    }

    private UUID companyId() {
        return companies.findByCompanyCode(companyCode == null ? "" : companyCode.trim())
                .filter(Company::isActive)
                .map(Company::getCompanyId)
                .orElseThrow(() -> new BusinessRuleException(ErrorCode.SERVICE_UNAVAILABLE, UNAVAILABLE));
    }

    /** A 10-digit Indian mobile number (a leading +91 / 91 / 0 is dropped). */
    static String mobile(String raw) {
        String d = raw == null ? "" : raw.replaceAll("[^0-9]", "");
        if (d.length() == 12 && d.startsWith("91")) {
            d = d.substring(2);
        } else if (d.length() == 11 && d.startsWith("0")) {
            d = d.substring(1);
        }
        if (!d.matches("^[6-9][0-9]{9}$")) {
            throw new BusinessRuleException("Enter a valid 10-digit mobile number.");
        }
        return d;
    }

    private static int zeroIfNull(Integer n) {
        return n == null ? 0 : n;
    }

    private static boolean pincode(String p) {
        return p != null && p.trim().matches("^[1-9][0-9]{5}$");
    }

    private static String text(String s, int max) {
        if (s == null || s.isBlank()) {
            return null;
        }
        String t = s.trim().replaceAll("\\s+", " ");
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String upper(String s, int max) {
        String t = text(s, max);
        return t == null ? null : t.toUpperCase();
    }
}
