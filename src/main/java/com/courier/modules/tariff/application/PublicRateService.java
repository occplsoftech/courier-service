package com.courier.modules.tariff.application;

import com.courier.modules.company.domain.CompanyRepository;
import com.courier.modules.master.application.PincodeGeography;
import com.courier.modules.master.application.PackageTypeService;
import com.courier.modules.master.application.PincodeDemandLog;
import com.courier.modules.master.application.PincodeService;
import com.courier.shared.security.AuthenticatedUser;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.exception.BusinessRuleException;
import com.courier.shared.exception.ErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.function.Supplier;

/**
 * Zone tariff prices for the public website's rate calculator: the staff calculator's options
 * ({@link TariffQuoteService#quoteAll}) of one configured company ({@code app.public-rates.company-code}), never one the
 * caller chooses. Read-only. The quote runs as an actor without any role, because the staff services ask for a signed-in user.
 */
@Service
@RequiredArgsConstructor
public class PublicRateService {

    static final String NO_RATE = "We do not have an online rate for this shipment. Check the pincodes and weight, or contact us for a rate.";
    private static final UUID PUBLIC_ACTOR = new UUID(0L, 0L);
    /** Made anew at each start and never stored, so a visitor id cannot be turned back into an address. */
    private static final String VISITOR_SALT = UUID.randomUUID().toString();

    private final TariffQuoteService quotes;
    private final CompanyRepository companies;
    private final PincodeService pincodes;
    private final PackageTypeService packageTypes;

    @Value("${app.public-rates.company-code:}")
    private String companyCode;

    /** {@code address}: the caller's, only to tell visitors apart in the demand report. */
    public TariffQuoteService.Options rates(TariffQuoteService.QuoteInput input, String address) {
        UUID visitor = UUID.nameUUIDFromBytes((VISITOR_SALT + address).getBytes(StandardCharsets.UTF_8));
        UUID companyId = companyId();
        TariffQuoteService.Options options;
        try {
            options = CompanyContext.runAs(companyId, () -> asPublic(companyId, visitor, () -> quotes.quoteAll(input)));
        } catch (BusinessRuleException internal) {
            // The staff message names zones, cards and how to set them up; the public gets the outcome only.
            throw new BusinessRuleException(NO_RATE);
        }
        if (options.quotes().isEmpty()) {
            throw new BusinessRuleException(NO_RATE);
        }
        return options;
    }

    /** The volumetric divisor of each parcel service the website's company prices online. Read-only. */
    public List<TariffQuoteService.ServiceDivisor> divisors() {
        UUID companyId = companyId();
        return CompanyContext.runAs(companyId, () -> asPublic(companyId, quotes::volumetricDivisors));
    }

    /**
     * Area, city, district and state on file for a 6-digit pincode, for the website's rate calculator to show what the
     * visitor typed. Read-only (no postal-directory call, nothing created). Empty for an unknown or malformed pincode.
     */
    public Optional<PincodeGeography> place(String pincode) {
        if (pincode == null || !pincode.matches("^[1-9][0-9]{5}$")) {
            return Optional.empty();
        }
        UUID companyId = companyId();
        return CompanyContext.runAs(companyId, () -> asPublic(companyId, () -> pincodes.geography(pincode)));
    }

    /** Which of these package types are documents (the package type master's flag), for the website's document filter. */
    public Set<UUID> documentPackageTypes(Collection<UUID> packageTypeIds) {
        UUID companyId = companyId();
        return CompanyContext.runAs(companyId, () -> asPublic(companyId, () -> packageTypeIds.stream().distinct()
                .filter(id -> id != null && packageTypes.getById(id).isDocumentType()).collect(Collectors.toSet())));
    }

    private UUID companyId() {
        return companies.findByCompanyCode(companyCode == null ? "" : companyCode.trim())
                .filter(c -> c.isActive()).map(c -> c.getCompanyId())
                .orElseThrow(() -> new BusinessRuleException(ErrorCode.SERVICE_UNAVAILABLE, "Online rates are not available right now."));
    }

    private static <T> T asPublic(UUID companyId, Supplier<T> action) {
        return asPublic(companyId, PUBLIC_ACTOR, action);
    }

    private static <T> T asPublic(UUID companyId, UUID visitor, Supplier<T> action) {
        SecurityContext previous = SecurityContextHolder.getContext();
        SecurityContext scoped = SecurityContextHolder.createEmptyContext();
        AuthenticatedUser actor = new AuthenticatedUser(visitor, companyId, "public@website", Set.of(),
                PincodeDemandLog.WEBSITE_TOKEN);
        scoped.setAuthentication(new UsernamePasswordAuthenticationToken(actor, null, actor.authorities()));
        SecurityContextHolder.setContext(scoped);
        try {
            return action.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
