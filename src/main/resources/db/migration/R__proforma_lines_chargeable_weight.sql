-- A proforma's WEIGHT is copied from the booking when it is raised, so one raised before weights were rounded up (2026-12-28), or before the
-- invoice showed the chargeable weight (2027-01-02), still read 2.5 kg for a parcel charged on 3 kg (owner, 2027-01-02). Open proformas now
-- take the weight "Refresh from bookings" gives: the billing weight, else the chargeable weight, a parcel's at the next full kg and a
-- document's in grams, the same rule as CustomerInvoiceGenerator. Only the weight changes, no amount. Final invoices stay as issued.
-- Safe to run again. Repeatable, not versioned, so it applies in whatever order open branches with versioned migrations are merged.
UPDATE customer_invoice_lines l
  JOIN customer_invoices i ON i.id = l.invoice_id AND i.deleted = 0 AND i.approval_status = 'PENDING_APPROVAL'
  JOIN shipments s ON s.id = l.shipment_id AND s.company_id = l.company_id
  LEFT JOIN shipment_charges sc ON sc.shipment_id = s.id AND sc.deleted = 0
  LEFT JOIN master_package_types pt ON pt.id = s.package_type_id
   SET l.actual_weight = CASE WHEN CASE WHEN s.package_type_id IS NULL THEN s.shipment_type = 'DOCUMENT' ELSE COALESCE(pt.is_document, FALSE) END
                              THEN COALESCE(sc.billing_weight, s.chargeable_weight, s.actual_weight)
                              ELSE CEILING(COALESCE(sc.billing_weight, s.chargeable_weight, s.actual_weight)) END
 WHERE l.deleted = 0;

UPDATE customer_invoices i
  JOIN (SELECT invoice_id, SUM(actual_weight) AS kg FROM customer_invoice_lines WHERE deleted = 0 GROUP BY invoice_id) t ON t.invoice_id = i.id
   SET i.total_weight = t.kg
 WHERE i.deleted = 0 AND i.approval_status = 'PENDING_APPROVAL' AND i.total_weight <> t.kg;
