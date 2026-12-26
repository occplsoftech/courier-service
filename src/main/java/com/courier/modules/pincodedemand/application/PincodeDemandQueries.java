package com.courier.modules.pincodedemand.application;

import com.courier.modules.master.domain.GlobalMasters;
import com.courier.modules.master.domain.ServiceNetwork;
import com.courier.modules.pincodedemand.application.PincodeDemandService.Nearby;
import com.courier.modules.pincodedemand.application.PincodeDemandService.Request;
import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Plain SQL over the demand log and the geography masters. No authorization. */
@Component
@RequiredArgsConstructor
class PincodeDemandQueries {

    /** One request is one asker on one day, whatever products and areas they tried. */
    private static final String REQUEST = "CONCAT(h.asked_on, h.asker_key)";

    private final EntityManager em;

    record Hits(String pincode, int requests, int customers, int staff, int portal, int website, int api, LocalDate lastAsked) {
    }

    /** Something asked for at a PIN code, and whether it is on now. {@code name}: the area or service, null for the PIN code itself. */
    record Asked(String pincode, boolean onFile, boolean pincodeOn, String name, boolean on) {
    }

    /** Most asked first. */
    List<Hits> hits(UUID companyId, LocalDate from, LocalDate to) {
        return rows(bind(em.createNativeQuery("SELECT h.pincode, COUNT(DISTINCT " + REQUEST + ") n, COUNT(DISTINCT h.customer_id) c, "
                + of("STAFF") + of("PORTAL") + of("WEBSITE") + of("API") + "MAX(h.asked_on) "
                + "FROM pincode_demand_hits h WHERE h.company_id = :company AND h.asked_on BETWEEN :from AND :to "
                + "GROUP BY h.pincode ORDER BY n DESC, c DESC, h.pincode"), companyId, from, to)).stream()
                .map(r -> new Hits((String) r[0], num(r[1]), num(r[2]), num(r[3]), num(r[4]), num(r[5]), num(r[6]), date(r[7])))
                .toList();
    }

    private static String of(String source) {
        return "COUNT(DISTINCT CASE WHEN h.source = '" + source + "' THEN " + REQUEST + " END), ";
    }

    /** Each PIN code, area and service asked for in the period, with today's switches. An unset service switch counts as on. */
    List<Asked> asked(UUID companyId, LocalDate from, LocalDate to) {
        Query q = bind(em.createNativeQuery("""
                SELECT x.pincode, x.product, x.area_key, a.name, p.id IS NOT NULL, COALESCE(p.serviceable, 0),
                       COALESCE(pa.serviceable, 0),
                       COALESCE(CASE x.product WHEN 'DOCUMENT' THEN p.doc_serviceable WHEN 'SURFACE' THEN p.surface_serviceable
                           WHEN 'AIR' THEN p.air_serviceable WHEN 'AIR_CARGO' THEN p.air_cargo_serviceable
                           WHEN 'SURFACE_CARGO' THEN p.surface_cargo_serviceable WHEN 'PREMIUM' THEN p.premium_serviceable END, 1)
                FROM (SELECT DISTINCT h.pincode, h.product, h.area_key FROM pincode_demand_hits h
                      WHERE h.company_id = :company AND h.asked_on BETWEEN :from AND :to) x
                LEFT JOIN master_pincodes p ON p.company_id = :platform AND p.code = x.pincode AND p.deleted = 0
                LEFT JOIN master_areas a ON a.id = UNHEX(REPLACE(NULLIF(x.area_key, ''), '-', ''))
                LEFT JOIN master_pincode_areas pa ON pa.company_id = :platform AND pa.pincode_id = p.id AND pa.area_id = a.id
                    AND pa.deleted = 0"""), companyId, from, to)
                .setParameter("platform", TimeOrderedUuid.toBytes(GlobalMasters.PLATFORM_COMPANY_ID));
        List<Asked> out = new ArrayList<>();
        for (Object[] r : rows(q)) {
            String pin = (String) r[0];
            boolean onFile = on(r[4]);
            boolean pincodeOn = on(r[5]);
            boolean product = !"ANY".equals(r[1]);
            boolean area = !"".equals(r[2]);
            if (product) {
                out.add(new Asked(pin, onFile, pincodeOn, ServiceNetwork.valueOf((String) r[1]).label(), on(r[7])));
            }
            if (area) {
                out.add(new Asked(pin, onFile, pincodeOn, r[3] == null ? "An area" : (String) r[3], on(r[6])));
            }
            if (!product && !area) {
                out.add(new Asked(pin, onFile, pincodeOn, null, pincodeOn));
            }
        }
        return out;
    }

    List<Request> requests(UUID companyId, String pincode, LocalDate from, LocalDate to) {
        return rows(bind(em.createNativeQuery("""
                SELECT h.asked_on, h.source,
                       MAX(COALESCE(NULLIF(TRIM(c.company_name), ''), NULLIF(TRIM(CONCAT_WS(' ', c.first_name, c.last_name)), ''))),
                       MAX(COALESCE(NULLIF(TRIM(u.display_name), ''), NULLIF(TRIM(CONCAT_WS(' ', u.first_name, u.last_name)), ''))),
                       MAX(b.branch_name), GROUP_CONCAT(DISTINCT NULLIF(h.product, 'ANY') ORDER BY h.product)
                FROM pincode_demand_hits h
                LEFT JOIN customers c ON c.id = h.customer_id
                LEFT JOIN users u ON u.id = h.user_id
                LEFT JOIN branches b ON b.id = h.branch_id
                WHERE h.company_id = :company AND h.pincode = :pin AND h.asked_on BETWEEN :from AND :to
                GROUP BY h.asked_on, h.source, h.asker_key ORDER BY h.asked_on DESC, h.source LIMIT 200"""), companyId, from, to)
                .setParameter("pin", pincode)).stream()
                .map(r -> new Request(date(r[0]), (String) r[1], (String) r[2], (String) r[3], (String) r[4], products((String) r[5])))
                .toList();
    }

    /**
     * For each PIN code the active branch that already delivers closest: in the same taluka, else in the same district, by
     * the nearest PIN code number (the masters hold no map positions). None when no branch delivers in the district.
     */
    Map<String, Nearby> nearby(UUID companyId, List<String> pincodes) {
        Map<String, Nearby> out = new HashMap<>();
        for (String pin : pincodes) {
            rows(em.createNativeQuery("""
                    SELECT b.id, b.branch_name, p2.code, ci2.id = ci.id, EXISTS (SELECT 1 FROM partner_applications pa
                               WHERE pa.company_id = :company AND pa.branch_id = b.id AND pa.deleted = 0),
                           hub.branch_name, EXISTS (SELECT 1 FROM co_loader_lanes l WHERE l.company_id = :company
                               AND l.to_hub_id = hub.id AND l.status = 'LIVE' AND l.deleted = 0)
                    FROM master_pincodes p
                    JOIN master_areas a ON a.id = p.area_id
                    JOIN master_cities ci ON ci.id = a.city_id
                    JOIN master_cities ci2 ON ci2.district_id = ci.district_id
                    JOIN master_areas a2 ON a2.city_id = ci2.id
                    JOIN master_pincodes p2 ON p2.area_id = a2.id AND p2.deleted = 0 AND p2.id <> p.id
                    JOIN branch_pincode_mapping m ON m.company_id = :company AND m.pincode_id = p2.id AND m.deleted = 0
                    JOIN branches b ON b.id = m.branch_id AND b.status = 'ACTIVE' AND b.deleted = 0
                    LEFT JOIN branches hub ON hub.id = IF(b.branch_type = 'HUB', b.id, b.assigned_hub_id) AND hub.deleted = 0
                    WHERE p.company_id = :platform AND p.code = :pin AND p.deleted = 0
                    ORDER BY ci2.id = ci.id DESC, ABS(CAST(p2.code AS SIGNED) - CAST(p.code AS SIGNED)), p2.code LIMIT 1""")
                    .setParameter("company", TimeOrderedUuid.toBytes(companyId))
                    .setParameter("platform", TimeOrderedUuid.toBytes(GlobalMasters.PLATFORM_COMPANY_ID))
                    .setParameter("pin", pin)).forEach(r -> out.put(pin, new Nearby(TimeOrderedUuid.fromBytes((byte[]) r[0]),
                            (String) r[1], (String) r[2], on(r[3]), on(r[4]),
                            (String) r[5], on(r[6]))));
        }
        return out;
    }

    private static Query bind(Query q, UUID companyId, LocalDate from, LocalDate to) {
        return q.setParameter("company", TimeOrderedUuid.toBytes(companyId)).setParameter("from", from).setParameter("to", to);
    }

    @SuppressWarnings("unchecked")
    private static List<Object[]> rows(Query q) {
        return (List<Object[]>) q.getResultList();
    }

    private static String products(String csv) {
        return csv == null ? null : String.join(", ", java.util.Arrays.stream(csv.split(","))
                .map(p -> ServiceNetwork.valueOf(p).label()).toList());
    }

    private static int num(Object v) {
        return ((Number) v).intValue();
    }

    private static boolean on(Object v) {
        return v instanceof Boolean b ? b : v != null && ((Number) v).intValue() != 0;
    }

    private static LocalDate date(Object v) {
        return v instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) v;
    }
}
