package com.courier.modules.partnerapplication.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.SQLRestriction;
import org.hibernate.type.SqlTypes;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * One "Join with us" application from the public website. Written once by the applicant (after verifying their
 * mobile); afterwards the admin app changes only its {@link #status}, classification and {@link #branchId}, each recorded in
 * {@link PartnerApplicationHistory}. Holds no identity documents: those come later through KYC.
 */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "partner_applications")
// Repeated deliberately: Hibernate does not inherit @Filter from a @MappedSuperclass.
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class PartnerApplication extends CompanyOwnedEntity {

    @Column(name = "reference_no", nullable = false, length = 20, updatable = false)
    private String referenceNo;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "kind", nullable = false, length = 20, updatable = false)
    private PartnerApplicationKind kind = PartnerApplicationKind.FRANCHISE;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 20)
    private PartnerApplicationStatus status;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "franchise_type", length = 20)
    private FranchiseType franchiseType;

    /** Who owns the franchise; an application from the website is an outside owner's until staff say otherwise. */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "ownership", nullable = false, length = 10)
    private FranchiseOwnership ownership = FranchiseOwnership.OTHER;

    /** Set by staff; null until then. */
    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "location_tier", length = 10)
    private LocationTier locationTier;

    /** The branch created from this application once approved; null until then. */
    @JdbcTypeCode(SqlTypes.BINARY)
    @Column(name = "branch_id", columnDefinition = "BINARY(16)")
    private UUID branchId;

    @Column(name = "owner_name", nullable = false, length = 150)
    private String ownerName;

    @Column(name = "firm_name", length = 150)
    private String firmName;

    @Column(name = "mobile", nullable = false, length = 15)
    private String mobile;

    @Column(name = "whatsapp", length = 15)
    private String whatsapp;

    @Column(name = "email", length = 255)
    private String email;

    @Column(name = "office_pincode", length = 6)
    private String officePincode;

    @Column(name = "office_area", length = 150)
    private String officeArea;

    @Column(name = "office_city", length = 150)
    private String officeCity;

    @Column(name = "office_district", length = 150)
    private String officeDistrict;

    @Column(name = "office_state", length = 150)
    private String officeState;

    @Column(name = "office_address", length = 500)
    private String officeAddress;

    @Column(name = "business_experience", length = 40)
    private String businessExperience;

    @Column(name = "logistics_experience")
    private Boolean logisticsExperience;

    @Column(name = "monthly_turnover", length = 40)
    private String monthlyTurnover;

    @Column(name = "gst_number", length = 15)
    private String gstNumber;

    @Column(name = "udyam_number", length = 30)
    private String udyamNumber;

    // ---- revised form (V227)
    @Column(name = "office_zone", length = 150)
    private String officeZone;

    @Column(name = "office_taluka", length = 150)
    private String officeTaluka;

    @Column(name = "annual_income", length = 40)
    private String annualIncome;

    @Column(name = "has_office")
    private Boolean hasOffice;

    @Column(name = "office_area_sqft")
    private Integer officeAreaSqft;

    @Column(name = "has_vehicles")
    private Boolean hasVehicles;

    @Column(name = "two_wheelers")
    private Integer twoWheelers;

    @Column(name = "three_wheelers")
    private Integer threeWheelers;

    @Column(name = "four_wheelers")
    private Integer fourWheelers;

    @Column(name = "staff_count")
    private Integer staffCount;

    /** Why the applicant chose OCCPL and this franchise type. */
    @Column(name = "reason", length = 2000)
    private String reason;

    @Column(name = "mobile_verified_at")
    private Instant mobileVerifiedAt;

    @Column(name = "consent_at", nullable = false)
    private Instant consentAt;

    @Column(name = "source_ip", length = 45)
    private String sourceIp;

    // Asked on the website form since V295; null on older applications.

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "area_type", length = 20)
    private AreaType areaType;

    @Column(name = "industry_served", length = 150)
    private String industryServed;

    @Column(name = "nearest_airport", length = 100)
    private String nearestAirport;

    @Column(name = "airport_distance_km")
    private Integer airportDistanceKm;

    /** Coloaders, transporters and delivery partners they already work with. */
    @Column(name = "existing_tie_ups", length = 500)
    private String existingTieUps;

    @Column(name = "shipments_per_day")
    private Integer shipmentsPerDay;

    @Column(name = "key_shippers", length = 500)
    private String keyShippers;

    /** A Google Maps link to the office; checked on submission, so it is safe to show as a link. */
    @Column(name = "map_link", length = 500)
    private String mapLink;

    /** How they heard of us. */
    @Column(name = "lead_source", length = 40)
    private String leadSource;

    // Delivery partner (RIDER) only. The PIN codes they want to work in are in partner_application_pincodes.

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "vehicle_type", length = 20)
    private RiderVehicle vehicleType;

    @Column(name = "has_driving_licence")
    private Boolean hasDrivingLicence;

    /** An Android phone: the rider app runs on nothing else. */
    @Column(name = "has_smartphone")
    private Boolean hasSmartphone;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "work_type", length = 20)
    private WorkType workType;

    @Column(name = "can_start", length = 40)
    private String canStart;

    // BUSINESS_CLIENT only. ownerName is the contact person, firmName the company, office* the pickup address.

    @Column(name = "designation", length = 100)
    private String designation;

    @Column(name = "goods_type", length = 200)
    private String goodsType;

    @Column(name = "usual_weight", length = 40)
    private String usualWeight;

    /** Comma-separated {@link ClientService} names; read and written through {@link #clientServices()}. */
    @Column(name = "client_services", length = 150)
    private String clientServices;

    @Column(name = "ships_to", length = 40)
    private String shipsTo;

    // The terms agreed with an outside owner, set in the onboarding steps.

    @Column(name = "margin_percent", precision = 5, scale = 2)
    private BigDecimal marginPercent;

    @Column(name = "deposit_amount", precision = 12, scale = 2)
    private BigDecimal depositAmount;

    @Column(name = "agreement_signed_on")
    private LocalDate agreementSignedOn;

    @Column(name = "agreement_valid_till")
    private LocalDate agreementValidTill;

    /** Only a franchise has departments to approve it, onboarding steps, a tier and a branch. */
    public boolean isFranchise() {
        return kind == PartnerApplicationKind.FRANCHISE;
    }

    public Set<ClientService> clientServices() {
        if (clientServices == null || clientServices.isBlank()) {
            return EnumSet.noneOf(ClientService.class);
        }
        return Arrays.stream(clientServices.split(",")).map(ClientService::valueOf)
                .collect(Collectors.toCollection(() -> EnumSet.noneOf(ClientService.class)));
    }

    public void clientServices(Set<ClientService> chosen) {
        this.clientServices = chosen.stream().sorted().map(Enum::name).collect(Collectors.joining(","));
    }
}
