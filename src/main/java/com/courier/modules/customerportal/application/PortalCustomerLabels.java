package com.courier.modules.customerportal.application;

import com.courier.modules.customer.application.CustomerPortalLookup;
import com.courier.modules.customer.domain.Customer;
import com.courier.modules.shipment.application.ShipmentPortalQueries.PortalShipment;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Labels portal shipment rows with the customer (code and name) they belong to, so a parent account can tell its own
 * shipments from its sub-customers'. Only when the account has sub-customers; otherwise every row is its own and nothing
 * is looked up.
 */
@Component
@RequiredArgsConstructor
public class PortalCustomerLabels {

    private final CustomerPortalLookup customers;

    public List<PortalShipment> label(ActingCustomer acting, List<PortalShipment> rows) {
        if (rows == null || rows.isEmpty() || acting.visibleCustomerIds().size() <= 1) {
            return rows;
        }
        Map<UUID, Customer> byId = customers.byIds(acting.companyId(),
                rows.stream().map(PortalShipment::customerId).filter(Objects::nonNull).distinct().toList());
        return rows.stream().map(r -> label(r, byId)).toList();
    }

    public Page<PortalShipment> label(ActingCustomer acting, Page<PortalShipment> page) {
        if (page == null || page.isEmpty() || acting.visibleCustomerIds().size() <= 1) {
            return page;
        }
        Map<UUID, Customer> byId = customers.byIds(acting.companyId(),
                page.stream().map(PortalShipment::customerId).filter(Objects::nonNull).distinct().toList());
        return page.map(r -> label(r, byId));
    }

    public PortalShipment label(ActingCustomer acting, PortalShipment row) {
        return row == null ? null : label(acting, List.of(row)).get(0);
    }

    private static PortalShipment label(PortalShipment r, Map<UUID, Customer> byId) {
        Customer c = r.customerId() == null ? null : byId.get(r.customerId());
        return c == null ? r : r.withCustomer(c.getCustomerCode(), c.displayName());
    }
}
