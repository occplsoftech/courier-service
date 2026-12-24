package com.courier.modules.partnerapplication.application;

import com.courier.modules.company.domain.Company;
import com.courier.modules.company.domain.CompanyRepository;
import com.courier.modules.master.application.PincodeGeography;
import com.courier.modules.partnerapplication.domain.AreaType;
import com.courier.modules.partnerapplication.domain.FranchiseType;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.WorkType;
import com.courier.modules.partnerapplication.domain.RiderVehicle;
import com.courier.modules.partnerapplication.domain.ClientService;
import com.courier.modules.partnerapplication.domain.PartnerApplicationKind;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistoryRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationOtp;
import com.courier.modules.partnerapplication.domain.PartnerApplicationOtpRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincode;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincodeRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationRepository;
import com.courier.modules.partnerapplication.domain.PartnerApplicationStatus;
import com.courier.modules.partnerapplication.domain.PartnerService;
import com.courier.modules.tariff.application.PublicRateService;
import com.courier.shared.exception.BusinessRuleException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PublicPartnerApplicationServiceTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final String MOBILE = "9876543210";

    private final CompanyRepository companies = mock(CompanyRepository.class);
    private final PartnerApplicationRepository applications = mock(PartnerApplicationRepository.class);
    private final PartnerApplicationPincodeRepository pincodes = mock(PartnerApplicationPincodeRepository.class);
    private final PartnerApplicationHistoryRepository history = mock(PartnerApplicationHistoryRepository.class);
    private final PartnerApplicationOtpRepository otps = mock(PartnerApplicationOtpRepository.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final PartnerApplicationNotifier notifier = mock(PartnerApplicationNotifier.class);
    private final PublicRateService places = mock(PublicRateService.class);
    private PublicPartnerApplicationService service;

    @BeforeEach
    void setUp() {
        service = new PublicPartnerApplicationService(companies, applications, pincodes, history, otps, encoder, notifier,
                new PartnerApplicationLimiter(), places);
        ReflectionTestUtils.setField(service, "companyCode", "OCCPL");
        Company company = mock(Company.class);
        when(company.isActive()).thenReturn(true);
        when(company.getCompanyId()).thenReturn(COMPANY);
        when(companies.findByCompanyCode("OCCPL")).thenReturn(Optional.of(company));
        when(applications.save(any())).thenAnswer(i -> i.getArgument(0));
        when(applications.sequenceValue()).thenReturn(123L);
        when(otps.save(any())).thenAnswer(i -> i.getArgument(0));
        when(places.place(anyString())).thenReturn(Optional.of(
                new PincodeGeography("411005", "Shivajinagar", "Pune City", "Pune", "Maharashtra", "West")));
        when(notifier.sendCode(any(), anyString(), anyString())).thenReturn(true);
    }

    private void codeOnFile(String code) {
        PartnerApplicationOtp otp = new PartnerApplicationOtp();
        otp.setMobile(MOBILE);
        otp.setCodeHash(encoder.encode(code));
        otp.setExpiresAt(Instant.now().plusSeconds(300));
        when(otps.findRecent(eq(COMPANY), eq(MOBILE), any())).thenReturn(List.of(otp));
    }

    private static final PublicPartnerApplicationService.Capacity CAPACITY =
            new PublicPartnerApplicationService.Capacity(true, 250, true, 3, null, 1, 4);
    private static final List<PublicPartnerApplicationService.PincodeEntry> PINS = List.of(
            new PublicPartnerApplicationService.PincodeEntry("411005", EnumSet.of(PartnerService.DOCUMENT, PartnerService.PARCEL),
                    LocalTime.of(10, 30), LocalTime.of(15, 0)),
            new PublicPartnerApplicationService.PincodeEntry("411004", Set.of(PartnerService.REVERSE_PICKUP),
                    LocalTime.of(9, 0), LocalTime.of(12, 0)));

    private static PublicPartnerApplicationService.SubmitCommand command(String code) {
        return command(code, CAPACITY, PINS, "Ten years in courier booking in Pune.", null);
    }

    private static PublicPartnerApplicationService.SubmitCommand command(String code, PublicPartnerApplicationService.Capacity cap,
            List<PublicPartnerApplicationService.PincodeEntry> pins, String reason, String honeypot) {
        return new PublicPartnerApplicationService.SubmitCommand("+91 98765 43210", code, FranchiseType.BOOKING, " Ramesh  Patil ",
                "Patil Couriers", null, "ramesh@example.com", "411005", "Shop 4, FC Road", "1–3 years", true, "₹1 lakh – ₹3 lakh",
                "₹10 lakh – ₹25 lakh", "27abcde1234f1z5", null, cap, pins, reason, true, honeypot, null);
    }

    private static PublicPartnerApplicationService.SubmitCommand with(PublicPartnerApplicationService.Market market) {
        var c = command(null);
        return new PublicPartnerApplicationService.SubmitCommand(c.mobile(), c.code(), c.franchiseType(), c.ownerName(),
                c.firmName(), c.whatsapp(), c.email(), c.officePincode(), c.officeAddress(), c.businessExperience(),
                c.logisticsExperience(), c.monthlyTurnover(), c.annualIncome(), c.gstNumber(), c.udyamNumber(), c.capacity(),
                c.pincodes(), c.reason(), true, null, market);
    }

    @Test
    @DisplayName("the area and business answers are saved, and may all be missing")
    void market() {
        service.submit(with(new PublicPartnerApplicationService.Market(AreaType.INDUSTRIAL, " Auto  parts ", "Pune (PNQ)", 32,
                "VRL, local tempo", 150, "Bajaj vendors", "https://maps.app.goo.gl/AbC123", "Google search")), "10.1.0.1");
        ArgumentCaptor<PartnerApplication> app = ArgumentCaptor.forClass(PartnerApplication.class);
        verify(applications).save(app.capture());
        PartnerApplication a = app.getValue();
        assertThat(a.getAreaType()).isEqualTo(AreaType.INDUSTRIAL);
        assertThat(a.getIndustryServed()).isEqualTo("Auto parts");
        assertThat(a.getNearestAirport()).isEqualTo("Pune (PNQ)");
        assertThat(a.getAirportDistanceKm()).isEqualTo(32);
        assertThat(a.getExistingTieUps()).isEqualTo("VRL, local tempo");
        assertThat(a.getShipmentsPerDay()).isEqualTo(150);
        assertThat(a.getKeyShippers()).isEqualTo("Bajaj vendors");
        assertThat(a.getMapLink()).isEqualTo("https://maps.app.goo.gl/AbC123");
        assertThat(a.getLeadSource()).isEqualTo("Google search");
        service.submit(with(null), "10.1.0.2");
    }

    @Test
    @DisplayName("the map location must be a Google Maps link")
    void mapLink() {
        int ip = 0;
        for (String bad : List.of("javascript:alert(1)", "http://maps.google.com/?q=1,2", "https://google.com.evil.example/maps/x",
                "https://evil.example/https://maps.google.com/", "https://www.google.com/url?q=https://evil.example")) {
            String from = "10.2.0." + ++ip;
            assertThatThrownBy(() -> service.submit(with(new PublicPartnerApplicationService.Market(null, null, null, null, null,
                    null, null, bad, null)), from)).as(bad).hasMessageContaining("Google Maps link");
        }
        verify(applications, never()).save(any());
        for (String ok : List.of("https://www.google.com/maps?q=18.52,73.85", "https://maps.google.com/?q=18.52,73.85",
                "https://goo.gl/maps/abc", "https://www.google.co.in/maps/place/Pune")) {
            service.submit(with(new PublicPartnerApplicationService.Market(null, null, null, null, null, null, null, ok, null)),
                    "10.2.0." + ++ip);
        }
    }

    @Test
    @DisplayName("sends a 6-digit code to the mobile and stores only its hash")
    void sendsCode() {
        long ttl = service.sendCode("98765 43210", "1.2.3.4");

        assertThat(ttl).isEqualTo(600);
        ArgumentCaptor<String> code = ArgumentCaptor.forClass(String.class);
        verify(notifier).sendCode(eq(COMPANY), eq(MOBILE), code.capture());
        assertThat(code.getValue()).matches("\\d{6}");
        ArgumentCaptor<PartnerApplicationOtp> saved = ArgumentCaptor.forClass(PartnerApplicationOtp.class);
        verify(otps).save(saved.capture());
        assertThat(saved.getValue().getCodeHash()).isNotEqualTo(code.getValue());
        assertThat(encoder.matches(code.getValue(), saved.getValue().getCodeHash())).isTrue();
    }

    @Test
    @DisplayName("refuses a mobile number that is not a 10-digit Indian mobile")
    void badMobile() {
        assertThatThrownBy(() -> service.sendCode("12345", "1.2.3.4")).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("10-digit");
    }

    @Test
    @DisplayName("says so when SMS is not set up, instead of pretending a code was sent")
    void noSms() {
        when(notifier.sendCode(any(), anyString(), anyString())).thenReturn(false);
        assertThatThrownBy(() -> service.sendCode(MOBILE, "1.2.3.4")).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("could not send a code");
    }

    @Test
    @DisplayName("with the right code: saves the application, its PIN codes and a timeline entry, and returns FR-000123")
    void submits() {
        codeOnFile("123456");

        var result = service.submit(command("123456"), "1.2.3.4");

        assertThat(result.referenceNo()).isEqualTo("FR-000123");
        assertThat(result.alreadyApplied()).isFalse();
        ArgumentCaptor<PartnerApplication> app = ArgumentCaptor.forClass(PartnerApplication.class);
        verify(applications).save(app.capture());
        PartnerApplication a = app.getValue();
        assertThat(a.getStatus()).isEqualTo(PartnerApplicationStatus.NEW);
        assertThat(a.getMobile()).isEqualTo(MOBILE);
        assertThat(a.getOwnerName()).isEqualTo("Ramesh Patil");
        assertThat(a.getOfficeDistrict()).isEqualTo("Pune");
        assertThat(a.getGstNumber()).isEqualTo("27ABCDE1234F1Z5");
        assertThat(a.getCompanyId()).isEqualTo(COMPANY);
        assertThat(a.getMobileVerifiedAt()).isNotNull();
        assertThat(a.getOfficeZone()).isEqualTo("West");
        assertThat(a.getOfficeTaluka()).isEqualTo("Pune City");
        assertThat(a.getAnnualIncome()).isEqualTo("₹10 lakh – ₹25 lakh");
        assertThat(a.getOfficeAreaSqft()).isEqualTo(250);
        assertThat(a.getTwoWheelers()).isEqualTo(3);
        assertThat(a.getThreeWheelers()).isZero();
        assertThat(a.getStaffCount()).isEqualTo(4);
        assertThat(a.getReason()).startsWith("Ten years");
        ArgumentCaptor<PartnerApplicationPincode> pin = ArgumentCaptor.forClass(PartnerApplicationPincode.class);
        verify(pincodes, org.mockito.Mockito.times(2)).save(pin.capture());
        assertThat(pin.getAllValues().get(0).getServices()).isEqualTo("DOCUMENT,PARCEL");
        assertThat(pin.getAllValues().get(0).getFirstCutoffTime()).isEqualTo(LocalTime.of(10, 30));
        assertThat(pin.getAllValues().get(0).getSecondCutoffTime()).isEqualTo(LocalTime.of(15, 0));
        assertThat(pin.getAllValues().get(0).getZone()).isEqualTo("West");
        // Cut-offs belong to Premium / Document only: dropped where it is not offered.
        assertThat(pin.getAllValues().get(1).getFirstCutoffTime()).isEqualTo(LocalTime.of(9, 0));
        assertThat(pin.getAllValues().get(1).getSecondCutoffTime()).isEqualTo(LocalTime.of(12, 0));
        verify(history).save(any(PartnerApplicationHistory.class));
        verify(notifier).submitted(COMPANY, a);
    }

    @Test
    @DisplayName("without a code: saves the application with the mobile not verified, checking no code")
    void submitsWithoutCode() {
        var result = service.submit(command(null), "1.2.3.4");

        assertThat(result.referenceNo()).isEqualTo("FR-000123");
        ArgumentCaptor<PartnerApplication> app = ArgumentCaptor.forClass(PartnerApplication.class);
        verify(applications).save(app.capture());
        assertThat(app.getValue().getMobileVerifiedAt()).isNull();
        org.mockito.Mockito.verifyNoInteractions(otps);
        verify(notifier).submitted(COMPANY, app.getValue());
    }

    @Test
    @DisplayName("a wrong code is refused and counted; nothing is saved")
    void wrongCode() {
        codeOnFile("123456");

        assertThatThrownBy(() -> service.submit(command("654321"), "1.2.3.4")).isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("not right");
        verify(applications, never()).save(any());
    }

    @Test
    @DisplayName("a mobile with an open application gets that reference back, not a second application")
    void alreadyApplied() {
        codeOnFile("123456");
        PartnerApplication open = new PartnerApplication();
        open.setReferenceNo("FR-000007");
        open.setStatus(PartnerApplicationStatus.CONTACTED);
        when(applications.findByMobile(COMPANY, MOBILE)).thenReturn(List.of(open));

        var result = service.submit(command("123456"), "1.2.3.4");

        assertThat(result.referenceNo()).isEqualTo("FR-000007");
        assertThat(result.alreadyApplied()).isTrue();
        verify(applications, never()).save(any());
    }

    @Test
    @DisplayName("a PIN code with no service chosen is refused before the code is checked")
    void pincodeNeedsService() {
        var c = command("123456");
        var bad = command(c.code(), CAPACITY, List.of(new PublicPartnerApplicationService.PincodeEntry("411005", Set.of())),
                c.reason(), null);

        assertThatThrownBy(() -> service.submit(bad, "1.2.3.4")).hasMessageContaining("at least one service");
        verify(otps, never()).findRecent(any(), anyString(), any());
    }

    @Test
    @DisplayName("the hidden honeypot field filled in means a bot: refused")
    void honeypot() {
        var c = command("123456");
        var bot = command(c.code(), CAPACITY, PINS, c.reason(), "http://spam");

        assertThatThrownBy(() -> service.submit(bot, "1.2.3.4")).isInstanceOf(BusinessRuleException.class);
        verify(applications, never()).save(any());
    }

    @Test
    @DisplayName("not available when the website's company is not set up")
    void noCompany() {
        ReflectionTestUtils.setField(service, "companyCode", "");
        assertThatThrownBy(() -> service.sendCode(MOBILE, "1.2.3.4")).hasMessageContaining("not available");
    }

    @Test
    @DisplayName("Premium / Document needs the first cut-off; the second is optional but must be later")
    void premiumNeedsCutoffs() {
        var none = command(null, CAPACITY, List.of(new PublicPartnerApplicationService.PincodeEntry("411005",
                Set.of(PartnerService.DOCUMENT))), "Reason", null);
        assertThatThrownBy(() -> service.submit(none, "1.2.3.4")).hasMessageContaining("first cut-off");
        var backwards = command(null, CAPACITY, List.of(new PublicPartnerApplicationService.PincodeEntry("411005",
                Set.of(PartnerService.DOCUMENT), LocalTime.of(15, 0), LocalTime.of(11, 0))), "Reason", null);
        assertThatThrownBy(() -> service.submit(backwards, "1.2.3.4")).hasMessageContaining("later than the first");
        verify(applications, never()).save(any());

        var firstOnly = command(null, CAPACITY, List.of(new PublicPartnerApplicationService.PincodeEntry("411005",
                Set.of(PartnerService.DOCUMENT), LocalTime.of(10, 30), null)), "Reason", null);
        service.submit(firstOnly, "1.2.3.5");
        verify(applications).save(any());
    }

    @Test
    @DisplayName("office, vehicles, staff and the reason are required; office area and vehicle counts only when Yes")
    void capacityAndReason() {
        assertThatThrownBy(() -> service.submit(command(null, new PublicPartnerApplicationService.Capacity(null, null, false,
                null, null, null, 2), PINS, "R", null), "10.0.0.1")).hasMessageContaining("whether you have an office");
        assertThatThrownBy(() -> service.submit(command(null, new PublicPartnerApplicationService.Capacity(true, null, false,
                null, null, null, 2), PINS, "R", null), "10.0.0.2")).hasMessageContaining("square feet");
        assertThatThrownBy(() -> service.submit(command(null, new PublicPartnerApplicationService.Capacity(false, null, true,
                0, 0, 0, 2), PINS, "R", null), "10.0.0.3")).hasMessageContaining("2-, 3- or 4-wheelers");
        assertThatThrownBy(() -> service.submit(command(null, new PublicPartnerApplicationService.Capacity(false, null, false,
                null, null, null, null), PINS, "R", null), "10.0.0.4")).hasMessageContaining("number of staff");
        assertThatThrownBy(() -> service.submit(command(null, CAPACITY, PINS, "  ", null), "10.0.0.5"))
                .hasMessageContaining("why you have chosen OCCPL");
        verify(applications, never()).save(any());

        service.submit(command(null, new PublicPartnerApplicationService.Capacity(false, 900, false, 5, 5, 5, 0), PINS, "R",
                null), "10.0.0.6");
        ArgumentCaptor<PartnerApplication> app = ArgumentCaptor.forClass(PartnerApplication.class);
        verify(applications).save(app.capture());
        assertThat(app.getValue().getOfficeAreaSqft()).isNull();
        assertThat(app.getValue().getTwoWheelers()).isNull();
        assertThat(app.getValue().getStaffCount()).isZero();
    }

    // ------------------------------------------------------------------ delivery partners and business clients

    private static PublicPartnerApplicationService.Contact contact(String email, String honeypot) {
        return new PublicPartnerApplicationService.Contact(" Sunil  More ", "+91 98765 43210", null, email, "411005",
                "Room 2, Karve Road", "Google search", null, true, honeypot);
    }

    private static PublicPartnerApplicationService.RiderCommand rider(RiderVehicle vehicle, boolean licence, boolean adult,
                                                                      List<String> pins) {
        return new PublicPartnerApplicationService.RiderCommand(contact(null, null), adult, vehicle, licence, true,
                WorkType.PART_TIME, "1–3 years", "This week", pins);
    }

    private static PublicPartnerApplicationService.ClientCommand client(String email, String gst, Set<ClientService> services) {
        return new PublicPartnerApplicationService.ClientCommand(contact(email, null), "More Textiles", "Owner", gst,
                "Garments", "1 to 5 kg", 40, services, "All India", "Blue Dart");
    }

    private PartnerApplication savedApplication() {
        ArgumentCaptor<PartnerApplication> app = ArgumentCaptor.forClass(PartnerApplication.class);
        verify(applications).save(app.capture());
        return app.getValue();
    }

    @Test
    @DisplayName("a delivery partner is saved as RD- with the answers, and each PIN code once, without services")
    void rider() {
        var result = service.submitRider(rider(RiderVehicle.MOTORCYCLE, true, true, List.of("411005", " 411004 ", "411005")), "9.9.9.1");

        assertThat(result.referenceNo()).isEqualTo("RD-000123");
        PartnerApplication a = savedApplication();
        assertThat(a.getKind()).isEqualTo(PartnerApplicationKind.RIDER);
        assertThat(a.getStatus()).isEqualTo(PartnerApplicationStatus.NEW);
        assertThat(a.getOwnerName()).isEqualTo("Sunil More");
        assertThat(a.getVehicleType()).isEqualTo(RiderVehicle.MOTORCYCLE);
        assertThat(a.getWorkType()).isEqualTo(WorkType.PART_TIME);
        assertThat(a.getOfficeDistrict()).isEqualTo("Pune");
        ArgumentCaptor<PartnerApplicationPincode> pin = ArgumentCaptor.forClass(PartnerApplicationPincode.class);
        verify(pincodes, org.mockito.Mockito.times(2)).save(pin.capture());
        assertThat(pin.getAllValues()).extracting(PartnerApplicationPincode::getPincode).containsExactly("411005", "411004");
        assertThat(pin.getAllValues().get(0).getServices()).isEmpty();
        assertThat(pin.getAllValues().get(0).services()).isEmpty();
        verify(notifier).submitted(COMPANY, a);
    }

    @Test
    @DisplayName("a rider must be an adult, licensed for a motor vehicle, and name 1 to 20 valid PIN codes")
    void riderRefused() {
        List<String> one = List.of("411005");
        assertThatThrownBy(() -> service.submitRider(rider(RiderVehicle.MOTORCYCLE, true, false, one), "9.9.8.1"))
                .hasMessageContaining("18 or older");
        assertThatThrownBy(() -> service.submitRider(rider(RiderVehicle.VAN, false, true, one), "9.9.8.2"))
                .hasMessageContaining("driving licence");
        assertThatThrownBy(() -> service.submitRider(rider(RiderVehicle.VAN, true, true, List.of()), "9.9.8.3"))
                .hasMessageContaining("at least one PIN code");
        assertThatThrownBy(() -> service.submitRider(rider(RiderVehicle.VAN, true, true, List.of("41100")), "9.9.8.4"))
                .hasMessageContaining("6 digits");
        List<String> many = java.util.stream.IntStream.range(0, 21).mapToObj(i -> String.valueOf(411000 + i)).toList();
        assertThatThrownBy(() -> service.submitRider(rider(RiderVehicle.VAN, true, true, many), "9.9.8.5"))
                .hasMessageContaining("at most 20");
        verify(applications, never()).save(any());

        service.submitRider(rider(RiderVehicle.BICYCLE, false, true, one), "9.9.8.6");
        assertThat(savedApplication().getHasDrivingLicence()).isFalse();
    }

    @Test
    @DisplayName("a business client is saved as BC- with the company, contact and what they ship")
    void client() {
        var result = service.submitClient(client("a@b.in", "27abcde1234f1z5",
                EnumSet.of(ClientService.COD, ClientService.DOMESTIC_PARCEL)), "9.9.7.1");

        assertThat(result.referenceNo()).isEqualTo("BC-000123");
        PartnerApplication a = savedApplication();
        assertThat(a.getKind()).isEqualTo(PartnerApplicationKind.BUSINESS_CLIENT);
        assertThat(a.getFirmName()).isEqualTo("More Textiles");
        assertThat(a.getOwnerName()).isEqualTo("Sunil More");
        assertThat(a.getGstNumber()).isEqualTo("27ABCDE1234F1Z5");
        assertThat(a.getClientServices()).isEqualTo("DOMESTIC_PARCEL,COD");
        assertThat(a.getExistingTieUps()).isEqualTo("Blue Dart");
        verify(pincodes, never()).save(any());
    }

    @Test
    @DisplayName("a business client needs an e-mail, a proper GST number if any, and a service")
    void clientRefused() {
        Set<ClientService> cod = Set.of(ClientService.COD);
        assertThatThrownBy(() -> service.submitClient(client(null, null, cod), "9.9.6.1")).hasMessageContaining("e-mail");
        assertThatThrownBy(() -> service.submitClient(client("a@b.in", "27AB", cod), "9.9.6.2")).hasMessageContaining("GST");
        assertThatThrownBy(() -> service.submitClient(client("a@b.in", null, Set.of()), "9.9.6.3")).hasMessageContaining("service");
        verify(applications, never()).save(any());
    }

    @Test
    @DisplayName("an open application counts only for its own kind")
    void openPerKind() {
        PartnerApplication franchise = new PartnerApplication();
        franchise.setReferenceNo("FR-000007");
        franchise.setStatus(PartnerApplicationStatus.CONTACTED);
        PartnerApplication before = new PartnerApplication();
        before.setKind(PartnerApplicationKind.RIDER);
        before.setReferenceNo("RD-000008");
        before.setStatus(PartnerApplicationStatus.NEW);
        when(applications.findByMobile(COMPANY, MOBILE)).thenReturn(List.of(franchise));
        var first = service.submitRider(rider(RiderVehicle.NONE, false, true, List.of("411005")), "9.9.5.1");
        assertThat(first.alreadyApplied()).isFalse();
        when(applications.findByMobile(COMPANY, MOBILE)).thenReturn(List.of(before, franchise));
        var second = service.submitRider(rider(RiderVehicle.NONE, false, true, List.of("411005")), "9.9.5.1");
        assertThat(second.referenceNo()).isEqualTo("RD-000008");
        assertThat(second.alreadyApplied()).isTrue();
    }

    @Test
    @DisplayName("the honeypot and the five-an-hour limit cover the new forms, counted together")
    void botsAndLimit() {
        var bot = new PublicPartnerApplicationService.RiderCommand(contact(null, "http://spam"), true, RiderVehicle.NONE, false,
                true, WorkType.FULL_TIME, null, null, List.of("411005"));
        assertThatThrownBy(() -> service.submitRider(bot, "9.9.4.1")).hasMessageContaining("could not be accepted");
        var r = rider(RiderVehicle.NONE, false, true, List.of("411005"));
        var c = client("a@b.in", null, Set.of(ClientService.COD));
        service.submitRider(r, "9.9.4.1");
        service.submitClient(c, "9.9.4.1");
        service.submitRider(r, "9.9.4.1");
        service.submitClient(c, "9.9.4.1");
        assertThatThrownBy(() -> service.submitClient(c, "9.9.4.1")).isInstanceOf(BusinessRuleException.class);
    }
}
