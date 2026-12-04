package com.courier.modules.partnerapplication.api;

import com.courier.modules.partnerapplication.api.dto.PartnerApplicationHistoryResponse;
import com.courier.modules.partnerapplication.api.dto.PartnerApplicationResponse;
import com.courier.modules.partnerapplication.application.PartnerApplicationService;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincode;

import java.util.List;

final class PartnerApplicationMapper {

    private PartnerApplicationMapper() {
    }

    static PartnerApplicationResponse toResponse(PartnerApplication a) {
        return toResponse(a, null);
    }

    static PartnerApplicationResponse toResponse(PartnerApplicationService.Detail d) {
        return toResponse(d.application(), d.pincodes());
    }

    private static PartnerApplicationResponse toResponse(PartnerApplication a, List<PartnerApplicationPincode> pins) {
        return new PartnerApplicationResponse(a.getId(), a.getReferenceNo(), a.getKind(), a.getStatus(), a.getFranchiseType(),
                a.getOwnerName(), a.getFirmName(), a.getMobile(), a.getWhatsapp(), a.getEmail(), a.getOfficePincode(),
                a.getOfficeArea(), a.getOfficeCity(), a.getOfficeDistrict(), a.getOfficeState(), a.getOfficeAddress(),
                a.getBusinessExperience(), a.getLogisticsExperience(), a.getMonthlyTurnover(), a.getGstNumber(),
                a.getUdyamNumber(), a.getMobileVerifiedAt(), a.getCreatedAt(), a.getUpdatedAt(),
                pins == null ? null : pins.stream().map(p -> new PartnerApplicationResponse.Pincode(p.getPincode(),
                        p.getArea(), p.getDistrict(), p.getState(), p.services())).toList());
    }

    static PartnerApplicationHistoryResponse toResponse(PartnerApplicationHistory h, String changedByName) {
        return new PartnerApplicationHistoryResponse(h.getId(), h.getAction(), h.getFromStatus(), h.getToStatus(), h.getNote(),
                h.getChangedByUserId(), changedByName, h.getCreatedAt());
    }
}
