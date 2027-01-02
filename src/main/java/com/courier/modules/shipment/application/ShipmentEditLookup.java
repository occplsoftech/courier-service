package com.courier.modules.shipment.application;

import com.courier.shared.domain.TimeOrderedUuid;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Component;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** What other modules already did with a shipment's money, for the warnings and locks of an edit. Read-only SQL. */
@Component
public class ShipmentEditLookup {

    @PersistenceContext
    private EntityManager em;

    /** The customer invoice the shipment is billed on, or null. */
    public String invoiceNumber(UUID companyId, UUID shipmentId) {
        List<?> found = em.createNativeQuery("""
                SELECT i.invoice_number FROM customer_invoice_lines l JOIN customer_invoices i ON i.id = l.invoice_id
                WHERE l.company_id = :c AND l.shipment_id = :s AND l.deleted = 0 AND i.deleted = 0 LIMIT 1""")
                .setParameter("c", TimeOrderedUuid.toBytes(companyId))
                .setParameter("s", TimeOrderedUuid.toBytes(shipmentId)).getResultList();
        return found.isEmpty() || found.get(0) == null ? null : found.get(0).toString();
    }

    /** The final (not proforma) customer invoice the shipment is billed on, or null. */
    public String finalInvoiceNumber(UUID companyId, UUID shipmentId) {
        List<?> found = em.createNativeQuery("""
                SELECT i.invoice_number FROM customer_invoice_lines l JOIN customer_invoices i ON i.id = l.invoice_id
                WHERE l.company_id = :c AND l.shipment_id = :s AND l.deleted = 0 AND i.deleted = 0
                  AND i.approval_status = 'APPROVED' LIMIT 1""")
                .setParameter("c", TimeOrderedUuid.toBytes(companyId))
                .setParameter("s", TimeOrderedUuid.toBytes(shipmentId)).getResultList();
        return found.isEmpty() || found.get(0) == null ? null : found.get(0).toString();
    }

    /** The issued (not cancelled) cash bill the shipment is on, or null. */
    public String cashBillNumber(UUID companyId, UUID shipmentId) {
        List<?> found = em.createNativeQuery("""
                SELECT b.bill_number FROM cash_bill_shipments l JOIN cash_bills b ON b.id = l.bill_id
                WHERE l.company_id = :c AND l.shipment_id = :s AND l.live = 1 AND b.status = 'ISSUED' LIMIT 1""")
                .setParameter("c", TimeOrderedUuid.toBytes(companyId))
                .setParameter("s", TimeOrderedUuid.toBytes(shipmentId)).getResultList();
        return found.isEmpty() || found.get(0) == null ? null : found.get(0).toString();
    }

    /** The kinds of wallet entries (SBK, TPY, COM...) on the shipment's number. */
    public Set<String> walletEntryTypes(UUID companyId, String shipmentNumber) {
        Set<String> types = new HashSet<>();
        for (Object type : em.createNativeQuery("""
                SELECT DISTINCT t.sub_transaction_type FROM wallet_transactions t
                WHERE t.company_id = :c AND t.reference_type = 'SHIPMENT' AND t.reference_id = :n AND t.deleted = 0""")
                .setParameter("c", TimeOrderedUuid.toBytes(companyId))
                .setParameter("n", shipmentNumber).getResultList()) {
            types.add(String.valueOf(type));
        }
        return types;
    }
}
