package com.courier.modules.vendorbilling.costing;

import com.courier.modules.manifest.domain.ManifestCloseCheckPort;
import com.courier.modules.shipment.application.OpsMenuAccess;
import com.courier.modules.vendorbilling.domain.Leg;
import com.courier.modules.vendorbilling.domain.PartnerRole;
import com.courier.shared.company.CompanyContext;
import com.courier.shared.security.CreatedRoles;
import com.courier.shared.security.SecurityUtils;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The forwarding manifest's cost estimate and close check (phase 8). A manifest about to leave is priced as of today for
 * the co-loader it goes with (linehaul) and its vendor (each shipment's last mile), without writing anything. A parcel
 * that a billing partner could not be paid for stops it from leaving; a co-loader or vendor that is not set up as a
 * billing partner is shown but never stops it (they are not billed through this module).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ManifestCostCheck implements ManifestCloseCheckPort {

    private final CostSources sources;
    private final CostLineService costLines;

    /** Holds a created-role caller to the manifests they may open; lazy, the manifest service uses this class as its
     *  close check. Absent in tests that build the check by hand. */
    private com.courier.modules.manifest.application.ManifestService manifestService;

    @org.springframework.beans.factory.annotation.Autowired
    void setManifestService(@org.springframework.context.annotation.Lazy
                            com.courier.modules.manifest.application.ManifestService manifestService) {
        this.manifestService = manifestService;
    }

    /** One partner's part of the estimate: the leg, who, whether billed here, totals and each unit. */
    public record LegEstimate(Leg leg, PartnerRole role, String partnerName, boolean billingPartner, BigDecimal taxable,
                              BigDecimal gst, int problems, List<Line> lines) {
    }

    /** A unit (the manifest LR or one shipment): its amount before GST, or why it cannot be priced. */
    public record Line(String ref, BigDecimal taxable, BigDecimal gst, String problem, boolean fixed) {
    }

    /** {@code blocked}: a billing partner could not be paid for a parcel, so the manifest cannot leave yet. */
    public record Estimate(LocalDate pricedOn, List<LegEstimate> legs, boolean blocked) {
    }

    @Transactional
    @PreAuthorize("hasAuthority('MANIFEST_DISPATCH')" + OpsMenuAccess.DISPATCH)
    public Estimate estimate(UUID manifestId, UUID coLoaderId) {
        if (manifestService != null && CreatedRoles.onlyCreatedRoles(SecurityUtils.requireCurrentUser())) {
            manifestService.getById(manifestId); // a created role: 404 unless the manifest is one they may open
        }
        LocalDate today = LocalDate.now(CostSources.INDIA);
        Map<String, List<CostLineService.Quote>> byLeg = new LinkedHashMap<>();
        for (CostWork w : sources.forwardingWork(manifestId, coLoaderId, today)) {
            for (CostLineService.Quote q : costLines.quote(w)) byLeg.computeIfAbsent(q.leg() + "/" + q.role(), k -> new ArrayList<>()).add(q);
        }
        List<LegEstimate> legs = new ArrayList<>();
        boolean blocked = false;
        for (List<CostLineService.Quote> qs : byLeg.values()) {
            CostLineService.Quote first = qs.get(0);
            boolean billed = first.partnerId() != null;
            BigDecimal taxable = BigDecimal.ZERO;
            BigDecimal gst = BigDecimal.ZERO;
            int problems = 0;
            List<Line> lines = new ArrayList<>();
            for (CostLineService.Quote q : qs) {
                if (q.problem() != null) problems++;
                else {
                    taxable = taxable.add(q.taxable());
                    gst = gst.add(q.gst());
                }
                lines.add(new Line(q.ref(), q.taxable(), q.gst(), q.problem(), q.fixed()));
            }
            if (billed && problems > 0) blocked = true;
            legs.add(new LegEstimate(first.leg(), first.role(), first.partnerName(), billed, taxable, gst, problems, lines));
        }
        return new Estimate(today, legs, blocked);
    }

    @Override
    public List<Problem> problems(UUID companyId, UUID manifestId, UUID coLoaderId) {
        try {
            return CompanyContext.runAs(companyId, () -> {
                List<Problem> out = new ArrayList<>();
                LocalDate today = LocalDate.now(CostSources.INDIA);
                for (CostWork w : sources.forwardingWork(manifestId, coLoaderId, today)) {
                    for (CostLineService.Quote q : costLines.quote(w)) {
                        if (q.partnerId() != null && q.problem() != null) out.add(new Problem(q.ref(), q.problem()));
                    }
                }
                return out;
            });
        } catch (RuntimeException e) {
            // A fault in the check itself must never stop the road: the handover is priced (or left unpriced) after it.
            log.warn("Close check of manifest {} failed; letting it leave: {}", manifestId, e.getMessage());
            return List.of();
        }
    }
}
