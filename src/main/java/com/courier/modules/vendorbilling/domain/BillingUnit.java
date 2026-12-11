package com.courier.modules.vendorbilling.domain;

/** What one cost line covers: one shipment's LR, or one LR for a whole manifest (usual for co-loaders). */
public enum BillingUnit { SHIPMENT_LR, MANIFEST_LR }
