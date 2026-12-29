package com.courier.modules.master.application;

import com.courier.modules.master.application.command.PincodeCommand;
import com.courier.modules.master.domain.Pincode;

/** Use cases for pincodes. See {@link MasterDataService} for the audiences. */
public interface PincodeService extends MasterDataService<Pincode, PincodeCommand> {

    /**
     * The pincode carrying this postal code. Same read audience as {@link #getById}.
     * Added for the Pricing Engine's serviceability check, which is handed a raw pincode
     * (what a booking screen or an external integration actually has) rather than an id.
     *
     * @throws com.courier.shared.exception.ResourceNotFoundException no such pincode
     */
    Pincode findByCode(String code);

    /** The networks the Pincode Master Sheet can switch on or off per pincode. */
    java.util.Set<com.courier.modules.master.domain.ServiceNetwork> SWITCHABLE =
            java.util.EnumSet.allOf(com.courier.modules.master.domain.ServiceNetwork.class);

    /**
     * Changes one network's coverage (Document, Surface, Air, Air Cargo, Surface Cargo, Premium) at a pincode: on/off, ODA
     * and TAT hours, each left as it is when null. Switching a network on also switches the pincode itself on when it was
     * off (otherwise the network switch would have no effect), with prepaid and pickup back on; COD stays as it is.
     * Same write audience as {@link #update}; audited like any pincode edit.
     *
     * @throws com.courier.shared.exception.ResourceNotFoundException no such pincode
     */
    Pincode setNetworkCoverage(String code, com.courier.modules.master.domain.ServiceNetwork network, Boolean serviceable,
                               Boolean oda, Integer tatHours);

    /** The pincodes carrying these postal codes, by code; codes not on file are left out. Same read audience as {@link #getById}. */
    java.util.Map<String, Pincode> findByCodes(java.util.Collection<String> codes);

    /**
     * Resolves the Area a raw pincode belongs to via the postal directory, auto-creating
     * whatever State/District/City/Area rows are missing. Same write audience as
     * {@link #create}, not the read one — this can create master rows.
     *
     * @return empty when the directory has no record of this pincode
     */
    java.util.Optional<PincodeAreaLookupResult> lookupPostalArea(String pincode);

    /**
     * The Area/City/District names already on file for this pincode's own Area link —
     * same read audience as {@link #getById}, unlike {@link #lookupPostalArea}, since
     * this never touches the postal directory or creates a row.
     *
     * @return empty when no pincode with this code is on file
     */
    java.util.Optional<PincodeGeography> geography(String code);

    /**
     * Same as {@link #geography(String)}, but when {@code areaId} is given, resolves the
     * Area/City/District off that specific Area link instead of the pincode's single fixed
     * "primary" one — for a pincode with several Areas, so a caller that knows which Area
     * was actually selected (e.g. a booked shipment's {@code destinationAreaId}) gets that
     * one back, not always the primary.
     *
     * @return empty when no pincode with this code is on file
     */
    java.util.Optional<PincodeGeography> geography(String code, java.util.UUID areaId);

    /**
     * The geography ids of this pincode's primary Area — for pricing a destination by
     * district/city (the customer portal's own-network rate). Same read audience as
     * {@link #getById}; never creates a row.
     *
     * @return empty when no pincode with this code is on file
     */
    java.util.Optional<PincodeLocation> location(String code);

    /** The 6-digit code of a pincode id, without the company check {@link #getById} applies. Empty when unknown. */
    java.util.Optional<String> codeOf(java.util.UUID pincodeId);

    /** Sets how far the pincode is, in km, for the ODA charge; null clears it. Audited like any pincode edit. */
    com.courier.modules.master.domain.Pincode setDistance(String code, Integer km);

    /** Serviceable pincodes that are ODA for a parcel service but have no distance: no ODA charge can be worked out there. */
    java.util.List<String> odaWithoutDistance();
}
