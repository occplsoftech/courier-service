package com.courier.modules.vendorbilling.domain;

/**
 * What one cost line covers: a whole manifest LR, or one shipment; or a month of a monthly fixed charge for one customer
 * (CUSTOMER) or for a rate line's group of customers (GROUP).
 */
public enum CostUnitType { MANIFEST, SHIPMENT, CUSTOMER, GROUP }
