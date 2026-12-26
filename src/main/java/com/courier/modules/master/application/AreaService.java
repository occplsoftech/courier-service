package com.courier.modules.master.application;

import com.courier.modules.master.application.command.AreaCommand;
import com.courier.modules.master.domain.Area;

import java.util.UUID;

/** Use cases for areas. See {@link MasterDataService} for the audiences. */
public interface AreaService extends MasterDataService<Area, AreaCommand> {

    /** Changes only the shown name. The area list is shared, so every company and pincode using the area sees it. */
    Area rename(UUID id, String name);
}
