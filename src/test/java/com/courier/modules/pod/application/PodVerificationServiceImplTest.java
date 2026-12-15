package com.courier.modules.pod.application;

import com.courier.modules.pod.application.provider.PodAnalysisRequest;
import com.courier.modules.pod.application.provider.PodAnalysisResult;
import com.courier.modules.pod.application.provider.PodProviderUnavailableException;
import com.courier.modules.pod.application.provider.PodVerificationProvider;
import com.courier.modules.pod.domain.PodVerification;
import com.courier.modules.pod.domain.PodVerificationRepository;
import com.courier.modules.pod.domain.PodVerificationStatus;
import com.courier.modules.shipment.application.ShipmentService;
import com.courier.modules.shipment.domain.Shipment;
import com.courier.modules.shipment.domain.ShipmentAsset;
import com.courier.modules.shipment.domain.ShipmentStatus;
import com.courier.shared.audit.application.AuditService;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ResourceNotFoundException;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.security.Roles;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PodVerificationServiceImplTest {

    private static final UUID COMPANY = UUID.randomUUID();
    private static final UUID CALLER = UUID.randomUUID();
    private static final UUID SHIPMENT_ID = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");

    @Mock private PodVerificationRepository podVerificationRepository;
    @Mock private ShipmentService shipmentService;
    @Mock private PodVerificationProvider provider;
    @Mock private AuditService auditService;

    private PodVerificationProperties properties;
    private PodVerificationServiceImpl service;

    @BeforeEach
    void setUp() {
        properties = new PodVerificationProperties();
        service = new PodVerificationServiceImpl(podVerificationRepository, shipmentService, provider,
                properties, auditService, Clock.fixed(NOW, ZoneOffset.UTC));
        CompanyContext.setCompanyId(COMPANY);
        signedIn(Roles.BRANCH_MANAGER);

        Shipment shipment = outForDeliveryShipment();
        when(shipmentService.getById(SHIPMENT_ID)).thenReturn(shipment);
        when(shipmentService.uploadPodFile(eq(SHIPMENT_ID), any())).thenReturn("https://store/pod/photo.jpg");
        when(shipmentService.attachPodAsset(eq(SHIPMENT_ID), anyString(), anyString()))
                .thenAnswer(i -> asset(i.getArgument(1)));
        when(podVerificationRepository.findDuplicatesWithinCompany(eq(COMPANY), anyString(), eq(SHIPMENT_ID)))
                .thenReturn(List.of());
        when(podVerificationRepository.save(any(PodVerification.class))).thenAnswer(i -> i.getArgument(0));
        when(provider.providerName()).thenReturn("heuristic-local");
        when(provider.modelName()).thenReturn("structural-v1");
    }

    @AfterEach
    void tearDown() {
        CompanyContext.clear();
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ verify

    @Test
    @DisplayName("deliveryPersonCannotUploadPodForOthersShipment: 404 before anything is analysed or stored")
    void deliveryPersonCannotUploadPodForOthersShipment() {
        org.mockito.Mockito.doThrow(new ResourceNotFoundException("Shipment", SHIPMENT_ID))
                .when(shipmentService).requireOwnDelivery(SHIPMENT_ID);

        assertThatThrownBy(() -> service.verify(SHIPMENT_ID, command("Ramesh")))
                .isInstanceOf(ResourceNotFoundException.class);
        verify(provider, never()).analyze(any());
        verify(shipmentService, never()).uploadPodFile(any(), any());
        verify(podVerificationRepository, never()).save(any());
    }

    @Test
    @DisplayName("verify is open to DELIVERY_PERSON; no other method of this service is")
    void onlyVerifyAdmitsDeliveryPerson() {
        assertThat(com.courier.modules.shipment.application.PreAuthorizeScan
                .methodsAdmitting(PodVerificationServiceImpl.class, Roles.DELIVERY_PERSON)).containsExactly("verify");
    }

    @Test
    @DisplayName("a high-confidence result still lands PENDING — AI never auto-decides")
    void highScoreStillPending() {
        when(provider.analyze(any())).thenReturn(result(92, false, false));

        PodVerification saved = service.verify(SHIPMENT_ID, command("Ramesh"));

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PENDING);
        assertThat(saved.getVerificationScore()).isEqualTo(92);
        verify(shipmentService).uploadPodFile(eq(SHIPMENT_ID), any());
        verify(shipmentService).attachPodAsset(eq(SHIPMENT_ID), eq("PHOTO"), anyString());
        // Commission only ever credits on a human/company approval (review()/uploadByCompany()),
        // never straight off verify() any more.
        verify(shipmentService, never()).markPodApproved(any());
    }

    @Test
    @DisplayName("a low-confidence result also lands PENDING, not an auto FAIL")
    void lowScoreAlsoPending() {
        when(provider.analyze(any())).thenReturn(result(30, false, false));

        PodVerification saved = service.verify(SHIPMENT_ID, command("Ramesh"));

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PENDING);
        assertThat(saved.getVerificationScore()).isEqualTo(30);
        verify(shipmentService, never()).markPodApproved(any());
    }

    @Test
    @DisplayName("missing signature is reflected in the persisted result, not itself a refusal")
    void missingSignatureRecorded() {
        when(provider.analyze(any())).thenReturn(new PodAnalysisResult(75,
                List.of("No signature detected on this delivery capture."), false, "GOOD",
                "Ramesh", "AWB1", null, false, false, false, null));

        PodVerification saved = service.verify(SHIPMENT_ID, command("Ramesh"));

        assertThat(saved.isSignatureDetected()).isFalse();
        assertThat(saved.reasons()).contains("No signature detected on this delivery capture.");
    }

    @Test
    @DisplayName("a duplicate-hash match is passed through to the provider and still lands PENDING")
    void duplicateSuspectedStillPending() {
        when(podVerificationRepository.findDuplicatesWithinCompany(eq(COMPANY), anyString(), eq(SHIPMENT_ID)))
                .thenReturn(List.of(mockExisting()));
        when(provider.analyze(any())).thenReturn(new PodAnalysisResult(95,
                List.of("This POD photo matches one already used on a different shipment — "
                        + "possible duplicate submission."),
                true, "GOOD", "Ramesh", "AWB1", null, false, true, false, null));

        PodVerification saved = service.verify(SHIPMENT_ID, command("Ramesh"));

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PENDING);

        ArgumentCaptor<PodAnalysisRequest> captor = ArgumentCaptor.forClass(PodAnalysisRequest.class);
        verify(provider).analyze(captor.capture());
        assertThat(captor.getValue().duplicateSuspectedByHash()).isTrue();
    }

    @Test
    @DisplayName("wrong AWB is passed through to the provider for cross-checking")
    void wrongAwbPassedToProvider() {
        when(provider.analyze(any())).thenReturn(result(40, false, false));

        service.verify(SHIPMENT_ID, new PodVerificationService.VerifyPodCommand(
                photoBytes(), "photo.jpg", "image/jpeg", null, null, null,
                "Ramesh", "WRONG-AWB", null, null, null));

        ArgumentCaptor<PodAnalysisRequest> captor = ArgumentCaptor.forClass(PodAnalysisRequest.class);
        verify(provider).analyze(captor.capture());
        assertThat(captor.getValue().claimedAwb()).isEqualTo("WRONG-AWB");
        assertThat(captor.getValue().shipmentActualAwb()).isEqualTo("TRK-000001");
    }

    @Test
    @DisplayName("a live-scanned QR value is passed through to the provider for cross-checking")
    void qrScanValuePassedToProvider() {
        when(provider.analyze(any())).thenReturn(result(95, true, false));

        service.verify(SHIPMENT_ID, new PodVerificationService.VerifyPodCommand(
                photoBytes(), "photo.jpg", "image/jpeg", null, null, null,
                "Ramesh", "TRK-000001", "SHP-000001", null, "TRK-000001"));

        ArgumentCaptor<PodAnalysisRequest> captor = ArgumentCaptor.forClass(PodAnalysisRequest.class);
        verify(provider).analyze(captor.capture());
        assertThat(captor.getValue().qrScanValue()).isEqualTo("TRK-000001");
    }

    @Test
    @DisplayName("an unavailable AI provider still lands PENDING, never a silent PASS")
    void providerUnavailableStillPending() {
        when(provider.analyze(any())).thenThrow(new PodProviderUnavailableException("down"));

        PodVerification saved = service.verify(SHIPMENT_ID, command("Ramesh"));

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PENDING);
        assertThat(saved.getAiProvider()).isEqualTo("unavailable");
    }

    @Test
    @DisplayName("verification is refused off an OUT_FOR_DELIVERY status")
    void wrongStatusRefused() {
        Shipment booked = outForDeliveryShipment();
        booked.setStatus(ShipmentStatus.BOOKED);
        when(shipmentService.getById(SHIPMENT_ID)).thenReturn(booked);

        assertThatThrownBy(() -> service.verify(SHIPMENT_ID, command("Ramesh")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessageContaining("OUT_FOR_DELIVERY");
        verify(provider, never()).analyze(any());
    }

    private Shipment deliveredShipment(boolean ownRecent) {
        Shipment d = outForDeliveryShipment();
        d.setStatus(ShipmentStatus.DELIVERED);
        when(shipmentService.getById(SHIPMENT_ID)).thenReturn(d);
        when(shipmentService.ownDeliveredWithin(SHIPMENT_ID, java.time.Duration.ofDays(7))).thenReturn(ownRecent);
        when(provider.analyze(any())).thenReturn(result(92, false, false));
        return d;
    }

    private void latestPod(PodVerificationStatus status) {
        when(podVerificationRepository.findLatestByShipmentIdWithinCompany(SHIPMENT_ID, COMPANY))
                .thenReturn(java.util.Optional.of(PodVerification.builder().shipmentId(SHIPMENT_ID)
                        .verificationStatus(status).build()));
    }

    @Test
    @DisplayName("verify admits DELIVERY_OPERATOR")
    void verifyAdmitsDeliveryOperator() throws Exception {
        var m = PodVerificationServiceImpl.class.getMethod("verify", UUID.class, PodVerificationService.VerifyPodCommand.class);
        String expr = m.getAnnotation(org.springframework.security.access.prepost.PreAuthorize.class).value();
        assertThat(expr).contains("'" + Roles.DELIVERY_OPERATOR + "'");
    }

    @Test
    @DisplayName("deliveredOwnRecentNoPodAccepted")
    void deliveredOwnRecentNoPodAccepted() {
        deliveredShipment(true);

        assertThat(service.verify(SHIPMENT_ID, command("Ramesh")).getVerificationStatus())
                .isEqualTo(PodVerificationStatus.PENDING);
    }

    @Test
    @DisplayName("deliveredOwnRejectedAccepted")
    void deliveredOwnRejectedAccepted() {
        deliveredShipment(true);
        latestPod(PodVerificationStatus.FAIL);

        assertThat(service.verify(SHIPMENT_ID, command("Ramesh")).getVerificationStatus())
                .isEqualTo(PodVerificationStatus.PENDING);
    }

    @Test
    @DisplayName("deliveredWithPendingPodRefused")
    void deliveredWithPendingPodRefused() {
        Shipment d = deliveredShipment(true);
        latestPod(PodVerificationStatus.PENDING);

        assertThatThrownBy(() -> service.verify(SHIPMENT_ID, command("Ramesh")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("POD already uploaded for " + d.getShipmentNumber() + ".");
        verify(provider, never()).analyze(any());
    }

    @Test
    @DisplayName("deliveredNotOwnOrOldRefused")
    void deliveredNotOwnOrOldRefused() {
        deliveredShipment(false);

        assertThatThrownBy(() -> service.verify(SHIPMENT_ID, command("Ramesh")))
                .isInstanceOf(BusinessRuleException.class)
                .hasMessage("POD after delivery is only for your own deliveries of the last 7 days.");
        verify(provider, never()).analyze(any());
    }

    @Test
    @DisplayName("a missing photo is refused before any AI call")
    void missingPhotoRefused() {
        assertThatThrownBy(() -> service.verify(SHIPMENT_ID, new PodVerificationService.VerifyPodCommand(
                null, null, null, null, null, null, "Ramesh", null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class);
        verify(provider, never()).analyze(any());
    }

    // ------------------------------------------------------------------ capture fields

    private PodVerification verifyWithCapture(Instant capturedAt, BigDecimal lat, BigDecimal lng,
                                              Integer accuracyM, Boolean locationAvailable) {
        when(provider.analyze(any())).thenReturn(result(90, true, false));
        return service.verify(SHIPMENT_ID, new PodVerificationService.VerifyPodCommand(
                photoBytes(), "photo.jpg", "image/jpeg", null, null, null,
                "Ramesh", "TRK-000001", "SHP-000001", null, null,
                capturedAt, lat, lng, accuracyM, locationAvailable));
    }

    @Test
    @DisplayName("captureFieldsStored")
    void captureFieldsStored() {
        Instant capturedAt = NOW.minusSeconds(30);
        PodVerification saved = verifyWithCapture(capturedAt, new BigDecimal("12.971599"),
                new BigDecimal("77.594566"), 8, true);

        assertThat(saved.getCapturedAt()).isEqualTo(capturedAt);
        assertThat(saved.getLatitude()).isEqualByComparingTo("12.971599");
        assertThat(saved.getLongitude()).isEqualByComparingTo("77.594566");
        assertThat(saved.getAccuracyM()).isEqualTo(8);
        assertThat(saved.getLocationAvailable()).isTrue();
        assertThat(saved.isClockMismatch()).isFalse();
        assertThat(saved.isAppCaptured()).isTrue();
    }

    @Test
    @DisplayName("clockMismatchWhenSixMinutesOff - past and future")
    void clockMismatchWhenSixMinutesOff() {
        assertThat(verifyWithCapture(NOW.minusSeconds(360), null, null, null, null).isClockMismatch()).isTrue();
        assertThat(verifyWithCapture(NOW.plusSeconds(360), null, null, null, null).isClockMismatch()).isTrue();
    }

    @Test
    @DisplayName("noClockMismatchWithinFiveMinutes")
    void noClockMismatchWithinFiveMinutes() {
        assertThat(verifyWithCapture(NOW.minusSeconds(299), null, null, null, null).isClockMismatch()).isFalse();
        assertThat(verifyWithCapture(NOW.minusSeconds(300), null, null, null, null).isClockMismatch()).isFalse();
        assertThat(verifyWithCapture(NOW, null, null, null, null).isClockMismatch()).isFalse();
    }

    @Test
    @DisplayName("clockMismatchWhenInFuture - a capture time ahead of the server by any amount is flagged")
    void clockMismatchWhenInFuture() {
        assertThat(verifyWithCapture(NOW.plusSeconds(300), null, null, null, null).isClockMismatch()).isTrue();
        assertThat(verifyWithCapture(NOW.plusSeconds(1), null, null, null, null).isClockMismatch()).isTrue();
    }

    @Test
    @DisplayName("noLocationStored - locationAvailable=false nulls coordinates even when sent")
    void noLocationStored() {
        PodVerification saved = verifyWithCapture(NOW, new BigDecimal("12.971599"),
                new BigDecimal("77.594566"), 8, false);

        assertThat(saved.getLocationAvailable()).isFalse();
        assertThat(saved.getLatitude()).isNull();
        assertThat(saved.getLongitude()).isNull();
        assertThat(saved.getAccuracyM()).isNull();
    }

    @Test
    @DisplayName("legacyUploadWithoutFields")
    void legacyUploadWithoutFields() {
        when(provider.analyze(any())).thenReturn(result(90, true, false));

        PodVerification saved = service.verify(SHIPMENT_ID, command("Ramesh"));

        assertThat(saved.getCapturedAt()).isNull();
        assertThat(saved.isClockMismatch()).isFalse();
        assertThat(saved.isAppCaptured()).isFalse();
        assertThat(saved.getLocationAvailable()).isNull();
    }

    // ------------------------------------------------------------------ getLatest

    @Test
    @DisplayName("getLatest 404s when no verification has been run")
    void getLatestNotFound() {
        when(podVerificationRepository.findAllByShipmentIdWithinCompany(SHIPMENT_ID, COMPANY))
                .thenReturn(List.of());

        assertThatThrownBy(() -> service.getLatest(SHIPMENT_ID)).isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("deliveryPersonCannotReadOthersPodVerification: 404 from the ownership check, nothing read")
    void deliveryPersonCannotReadOthersPodVerification() {
        org.mockito.Mockito.doThrow(new ResourceNotFoundException("Shipment", SHIPMENT_ID))
                .when(shipmentService).requireOwnDelivery(SHIPMENT_ID);
        when(podVerificationRepository.findLatestByShipmentIdWithinCompany(SHIPMENT_ID, COMPANY))
                .thenReturn(Optional.of(pendingVerification()));

        assertThatThrownBy(() -> service.getLatest(SHIPMENT_ID)).isInstanceOf(ResourceNotFoundException.class);
        verify(podVerificationRepository, never()).findLatestByShipmentIdWithinCompany(any(), any());
    }

    @Test
    @DisplayName("getLatest returns the newest verification for an own (or office) shipment")
    void getLatestOwn() {
        PodVerification existing = pendingVerification();
        when(podVerificationRepository.findAllByShipmentIdWithinCompany(SHIPMENT_ID, COMPANY))
                .thenReturn(List.of(existing));
        when(podVerificationRepository.findLatestByShipmentIdWithinCompany(SHIPMENT_ID, COMPANY))
                .thenReturn(Optional.of(existing));

        assertThat(service.getLatest(SHIPMENT_ID)).isSameAs(existing);
        verify(shipmentService).requireOwnDelivery(SHIPMENT_ID);
    }

    // ------------------------------------------------------------------ review

    @Test
    @DisplayName("approving a PENDING result moves it to PASS and stamps the reviewer")
    void approveMovesToPass() {
        PodVerification existing = pendingVerification();
        when(podVerificationRepository.findLatestByShipmentIdWithinCompany(SHIPMENT_ID, COMPANY))
                .thenReturn(Optional.of(existing));

        PodVerification saved = service.review(SHIPMENT_ID,
                new PodVerificationService.ReviewPodCommand(true, "Looks fine"));

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PASS);
        assertThat(saved.getReviewedBy()).isEqualTo(CALLER);
        assertThat(saved.getReviewedAt()).isNotNull();
        assertThat(saved.getReviewRemarks()).isEqualTo("Looks fine");
        verify(shipmentService).markPodApproved(SHIPMENT_ID);
    }

    @Test
    @DisplayName("rejecting a PENDING result moves it to FAIL")
    void rejectMovesToFail() {
        PodVerification existing = pendingVerification();
        when(podVerificationRepository.findLatestByShipmentIdWithinCompany(SHIPMENT_ID, COMPANY))
                .thenReturn(Optional.of(existing));

        PodVerification saved = service.review(SHIPMENT_ID,
                new PodVerificationService.ReviewPodCommand(false, "Unclear photo"));

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.FAIL);
        verify(shipmentService, never()).markPodApproved(any());
    }

    @Test
    @DisplayName("reviewing an already-decided verification is refused")
    void reviewIllegalWhenNotPending() {
        PodVerification existing = pendingVerification();
        existing.setVerificationStatus(PodVerificationStatus.PASS);
        when(podVerificationRepository.findLatestByShipmentIdWithinCompany(SHIPMENT_ID, COMPANY))
                .thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> service.review(SHIPMENT_ID,
                new PodVerificationService.ReviewPodCommand(true, null)))
                .isInstanceOf(BusinessRuleException.class);
    }

    // ------------------------------------------------------------------ uploadByCompany

    @Test
    @DisplayName("company upload always resolves to PASS, no AI call, and marks POD approved")
    void companyUploadAlwaysPasses() {
        PodVerification saved = service.uploadByCompany(SHIPMENT_ID, companyUploadCommand());

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PASS);
        assertThat(saved.getVerificationScore()).isEqualTo(100);
        assertThat(saved.getAiProvider()).isEqualTo("company-direct");
        verify(provider, never()).analyze(any());
        verify(shipmentService).uploadPodFile(eq(SHIPMENT_ID), any());
        verify(shipmentService).markPodApproved(SHIPMENT_ID);
    }

    @Test
    @DisplayName("company upload works against a DELIVERED shipment too, not just OUT_FOR_DELIVERY")
    void companyUploadAllowsDelivered() {
        Shipment delivered = outForDeliveryShipment();
        delivered.setStatus(ShipmentStatus.DELIVERED);
        when(shipmentService.getById(SHIPMENT_ID)).thenReturn(delivered);

        PodVerification saved = service.uploadByCompany(SHIPMENT_ID, companyUploadCommand());

        assertThat(saved.getVerificationStatus()).isEqualTo(PodVerificationStatus.PASS);
    }

    @Test
    @DisplayName("company upload on a shipment not yet delivered marks it DELIVERED to the receiver on the given date")
    void companyUploadMarksABookedShipmentDelivered() {
        Shipment booked = outForDeliveryShipment();
        booked.setStatus(ShipmentStatus.BOOKED);
        when(shipmentService.getById(SHIPMENT_ID)).thenReturn(booked);

        service.uploadByCompany(SHIPMENT_ID, companyUploadCommand());

        verify(shipmentService).markDeliveredForPod(eq(SHIPMENT_ID), eq(companyUploadCommand().receiverName()),
                eq(companyUploadCommand().deliveryDate()), any());
        verify(shipmentService).markPodApproved(SHIPMENT_ID);
    }

    @Test
    @DisplayName("company upload on a DELIVERED shipment does not deliver it again")
    void companyUploadOnDeliveredDoesNotRedeliver() {
        Shipment delivered = outForDeliveryShipment();
        delivered.setStatus(ShipmentStatus.DELIVERED);
        when(shipmentService.getById(SHIPMENT_ID)).thenReturn(delivered);

        service.uploadByCompany(SHIPMENT_ID, companyUploadCommand());

        verify(shipmentService, never()).markDeliveredForPod(any(), any(), any(), any());
    }

    @Test
    @DisplayName("company upload is refused for a cancelled shipment")
    void companyUploadRefusedForCancelled() {
        Shipment cancelled = outForDeliveryShipment();
        cancelled.setStatus(ShipmentStatus.CANCELLED);
        when(shipmentService.getById(SHIPMENT_ID)).thenReturn(cancelled);

        assertThatThrownBy(() -> service.uploadByCompany(SHIPMENT_ID, companyUploadCommand()))
                .isInstanceOf(BusinessRuleException.class);
        verify(shipmentService, never()).uploadPodFile(any(), any());
        verify(shipmentService, never()).markPodApproved(any());
    }

    @Test
    @DisplayName("company upload is refused without a photo, before any upload attempt")
    void companyUploadRefusedWithoutPhoto() {
        assertThatThrownBy(() -> service.uploadByCompany(SHIPMENT_ID,
                new PodVerificationService.CompanyUploadPodCommand(
                        null, null, null, null, null, null, "Ramesh",
                        null, null, null, null, null, null)))
                .isInstanceOf(BusinessRuleException.class);
        verify(shipmentService, never()).uploadPodFile(any(), any());
    }

    // ------------------------------------------------------------------ helpers

    private void signedIn(String role) {
        AuthenticatedUser principal = new AuthenticatedUser(CALLER, COMPANY, "user@test.local", Set.of(role), "jti");
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, principal.authorities()));
    }

    @Test
    @DisplayName("bulk upload: a photo of another branch's shipment gets its own no-match line, the rest of the batch goes on")
    void bulkUploadForeignPhotoIsAPerItemNoMatch() {
        signedIn("JYOTI_ROLE");
        when(provider.analyze(any())).thenReturn(
                new PodAnalysisResult(90, List.of(), true, "GOOD", "Ramesh", "TRK-000001", null, false, false, false, null),
                new PodAnalysisResult(90, List.of(), true, "GOOD", "Ramesh", "TRK-THEIRS", null, false, false, false, null));
        // ShipmentService.bulkTrack leaves another branch's shipment out for a created role.
        when(shipmentService.bulkTrack(List.of("TRK-000001"))).thenReturn(List.of(outForDeliveryShipment()));
        when(shipmentService.bulkTrack(List.of("TRK-THEIRS"))).thenReturn(List.of());

        List<PodVerificationService.BulkUploadPodOutcome> out = service.bulkUpload(List.of(
                new PodVerificationService.BulkUploadPodItem(photoBytes(), "own.jpg", "image/jpeg"),
                new PodVerificationService.BulkUploadPodItem(photoBytes(), "theirs.jpg", "image/jpeg")));

        assertThat(out).hasSize(2);
        assertThat(out.get(0).matchStatus()).isEqualTo(PodVerificationService.BulkUploadPodMatchStatus.MATCHED);
        assertThat(out.get(1).matchStatus()).isEqualTo(PodVerificationService.BulkUploadPodMatchStatus.NO_MATCH);
        assertThat(out.get(1).message()).startsWith("No shipment in this company matches");
        verify(shipmentService).uploadPodFile(eq(SHIPMENT_ID), any());
    }

    private static Shipment outForDeliveryShipment() {
        Shipment shipment = new Shipment();
        shipment.setId(SHIPMENT_ID);
        shipment.setShipmentNumber("SHP-000001");
        shipment.setTrackingNumber("TRK-000001");
        shipment.setStatus(ShipmentStatus.OUT_FOR_DELIVERY);
        return shipment;
    }

    private static ShipmentAsset asset(String kind) {
        ShipmentAsset asset = ShipmentAsset.builder().shipmentId(SHIPMENT_ID)
                .assetType(com.courier.modules.shipment.domain.ShipmentAssetType.POD)
                .kind(kind).assetUrl("https://store/pod/x.jpg").build();
        asset.setId(UUID.randomUUID());
        return asset;
    }

    private static byte[] photoBytes() {
        return new byte[]{1, 2, 3, 4};
    }

    private static PodVerificationService.CompanyUploadPodCommand companyUploadCommand() {
        return new PodVerificationService.CompanyUploadPodCommand(
                photoBytes(), "photo.jpg", "image/jpeg", null, null, null, "Ramesh",
                null, null, null, null, null, null);
    }

    private static PodVerificationService.VerifyPodCommand command(String receiverName) {
        return new PodVerificationService.VerifyPodCommand(
                photoBytes(), "photo.jpg", "image/jpeg", null, null, null,
                receiverName, "TRK-000001", "SHP-000001", null, null);
    }

    private static PodAnalysisResult result(int score, boolean signature, boolean mustReview) {
        return new PodAnalysisResult(score, List.of("scored"), signature, "GOOD",
                "Ramesh", "TRK-000001", null, false, mustReview, false, null);
    }

    private static PodVerification mockExisting() {
        PodVerification v = PodVerification.builder().shipmentId(UUID.randomUUID())
                .verificationStatus(PodVerificationStatus.PASS).verificationScore(90)
                .podHash("abc").aiProvider("heuristic-local").aiModel("structural-v1").build();
        v.setId(UUID.randomUUID());
        return v;
    }

    private static PodVerification pendingVerification() {
        PodVerification v = PodVerification.builder().shipmentId(SHIPMENT_ID)
                .verificationStatus(PodVerificationStatus.PENDING).verificationScore(70)
                .aiProvider("heuristic-local").aiModel("structural-v1").build();
        v.setId(UUID.randomUUID());
        return v;
    }
}
