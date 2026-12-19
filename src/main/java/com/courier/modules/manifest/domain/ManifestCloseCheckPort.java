package com.courier.modules.manifest.domain;

import java.util.List;
import java.util.UUID;

/**
 * The close check of a forwarding manifest (vendor billing phase 8): before a manifest leaves, every parcel on it must be
 * payable to the billing partners it is handed to. Supplied by {@code modules/vendorbilling}; a co-loader or vendor that
 * is not set up as a billing partner is not checked.
 */
public interface ManifestCloseCheckPort {

    /**
     * Whether a parcel no billing partner can be paid for stops its manifest leaving. Off for now (owner, 2026-12-19):
     * the dispatch screen still lists those parcels, they leave unpriced and are priced later (Cost Lines → price unpriced).
     */
    boolean BLOCKS_UNPRICED = false;


    /** A parcel (or the manifest LR) that could not be priced, and why. */
    record Problem(String ref, String reason) {
    }

    /** What stops the manifest from closing with this co-loader (null: none) and its vendor; empty when nothing does. */
    List<Problem> problems(UUID companyId, UUID manifestId, UUID coLoaderId);
}
