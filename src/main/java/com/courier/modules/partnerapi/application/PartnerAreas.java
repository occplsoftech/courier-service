package com.courier.modules.partnerapi.application;

import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The pincodes a partner may book to: those assigned to the customer one by one, and every pincode of an assigned city —
 * of the pincode master's serviceable pincodes. Read with plain SQL over the geography masters (global tables).
 */
@Component
public class PartnerAreas {

    @PersistenceContext
    private EntityManager em;

    public record Page(List<PartnerApiService.PincodeRow> rows, long total) {
    }

    private static final String ASSIGNED = """
            (p.code IN (SELECT x.pincode FROM partner_serviceable_areas x
                        WHERE x.company_id = :c AND x.customer_id = :k AND x.kind = 'PINCODE' AND x.deleted = 0)
             OR a.city_id IN (SELECT x.city_id FROM partner_serviceable_areas x
                              WHERE x.company_id = :c AND x.customer_id = :k AND x.kind = 'CITY' AND x.deleted = 0))""";

    private static final String FROM = """
            FROM master_pincodes p
            LEFT JOIN master_areas a ON a.id = p.area_id
            LEFT JOIN master_cities ci ON ci.id = a.city_id
            LEFT JOIN master_districts d ON d.id = ci.district_id
            LEFT JOIN master_states st ON st.id = d.state_id
            """;

    /** Whether the pincode (or its city) is assigned to the customer. */
    @Transactional(readOnly = true)
    public boolean allowed(UUID companyId, UUID customerId, String pincode, UUID cityId) {
        Number n = (Number) em.createNativeQuery("""
                        SELECT COUNT(*) FROM partner_serviceable_areas x
                        WHERE x.company_id = :c AND x.customer_id = :k AND x.deleted = 0
                          AND ((x.kind = 'PINCODE' AND x.pincode = :p) OR (x.kind = 'CITY' AND x.city_id = :city))""")
                .setParameter("c", TimeOrderedUuid.toBytes(companyId)).setParameter("k", TimeOrderedUuid.toBytes(customerId))
                .setParameter("p", pincode).setParameter("city", cityId == null ? new byte[16] : TimeOrderedUuid.toBytes(cityId))
                .getSingleResult();
        return n.longValue() > 0;
    }

    /** City, district and state of a pincode, as named in the masters. */
    @Transactional(readOnly = true)
    public Map<String, String> place(String pincode) {
        List<?> rows = em.createNativeQuery("SELECT ci.name, d.name, st.name " + FROM + " WHERE p.code = :p AND p.deleted = 0 LIMIT 1")
                .setParameter("p", pincode).getResultList();
        Map<String, String> m = new HashMap<>();
        if (!rows.isEmpty()) {
            Object[] r = (Object[]) rows.get(0);
            if (r[0] != null) m.put("city", r[0].toString());
            if (r[1] != null) m.put("district", r[1].toString());
            if (r[2] != null) m.put("state", r[2].toString());
        }
        return m;
    }

    /** The customer's serviceable pincodes, by pincode, a page at a time. */
    @Transactional(readOnly = true)
    public Page pincodes(UUID companyId, UUID customerId, int page, int size) {
        byte[] c = TimeOrderedUuid.toBytes(companyId), k = TimeOrderedUuid.toBytes(customerId);
        String where = " WHERE p.deleted = 0 AND p.serviceable = 1 AND " + ASSIGNED;
        Number total = (Number) em.createNativeQuery("SELECT COUNT(*) " + FROM + where)
                .setParameter("c", c).setParameter("k", k).getSingleResult();
        List<?> rows = em.createNativeQuery("SELECT p.code, ci.name, d.name, st.name, p.oda_applicable, p.zone " + FROM + where
                        + " ORDER BY p.code LIMIT :size OFFSET :off")
                .setParameter("c", c).setParameter("k", k).setParameter("size", size).setParameter("off", (long) page * size)
                .getResultList();
        List<PartnerApiService.PincodeRow> out = new ArrayList<>();
        for (Object row : rows) {
            Object[] r = (Object[]) row;
            out.add(new PartnerApiService.PincodeRow(str(r[0]), str(r[1]), str(r[2]), str(r[3]), truthy(r[4]), str(r[5])));
        }
        return new Page(out, total.longValue());
    }

    /** How many serviceable pincodes are assigned (for the admin screen). */
    @Transactional(readOnly = true)
    public long count(UUID companyId, UUID customerId) {
        return pincodes(companyId, customerId, 0, 1).total();
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static boolean truthy(Object o) {
        return o instanceof Boolean b ? b : o instanceof Number n && n.intValue() != 0;
    }
}
