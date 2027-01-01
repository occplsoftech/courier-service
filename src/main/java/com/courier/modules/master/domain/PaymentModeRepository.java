package com.courier.modules.master.domain;

import com.courier.shared.lookup.RememberedInRun;
import java.util.List;
import java.util.UUID;

/** Payment modes. */
@RememberedInRun
public interface PaymentModeRepository extends MasterDataRepository<PaymentMode> {

    /** TO_PAY-shaped modes for a company — collects at delivery, but is not cash-on-delivery
     *  (the consignee's amount). Used by the dashboard's "TO_PAY awaiting delivery" count,
     *  which needs the actual ids to filter shipments on rather than a fixed code. */
    List<PaymentMode> findByCompanyIdAndCollectAtDeliveryTrueAndCashOnDeliveryFalse(UUID companyId);

    /** To Be Billed (credit) modes: billed to a customer account rather than collected. */
    List<PaymentMode> findByCompanyIdAndRequiresCreditAccountTrue(UUID companyId);
}
