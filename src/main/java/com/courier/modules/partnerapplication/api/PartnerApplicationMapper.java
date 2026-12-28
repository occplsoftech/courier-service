package com.courier.modules.partnerapplication.api;

import com.courier.modules.company.domain.Branch;
import com.courier.modules.partnerapplication.api.dto.PartnerApplicationHistoryResponse;
import com.courier.modules.partnerapplication.api.dto.PartnerApplicationResponse;
import com.courier.modules.partnerapplication.application.PartnerApplicationService;
import com.courier.modules.partnerapplication.domain.PartnerApplication;
import com.courier.modules.partnerapplication.domain.PartnerApplicationHistory;
import com.courier.modules.partnerapplication.domain.PartnerApplicationKind;
import com.courier.modules.partnerapplication.domain.PartnerApplicationPincode;

import java.util.List;

final class PartnerApplicationMapper {

    private PartnerApplicationMapper() {
    }

    static PartnerApplicationResponse toResponse(PartnerApplication a) {
        return toResponse(a, null, null);
    }

    static PartnerApplicationResponse toResponse(PartnerApplicationService.Detail d) {
        return toResponse(d.application(), d.pincodes(), d.branch());
    }

    private static PartnerApplicationResponse toResponse(PartnerApplication a, List<PartnerApplicationPincode> pins, Branch branch) {
        return new PartnerApplicationResponse(a.getId(), a.getReferenceNo(), a.getKind(), a.getStatus(), a.getFranchiseType(),
                a.getOwnerName(), a.getFirmName(), a.getMobile(), a.getWhatsapp(), a.getEmail(), a.getOfficePincode(),
                a.getOfficeArea(), a.getOfficeCity(), a.getOfficeDistrict(), a.getOfficeState(), a.getOfficeTaluka(),
                a.getOfficeZone(), a.getOfficeAddress(),
                a.getBusinessExperience(), a.getLogisticsExperience(), a.getMonthlyTurnover(), a.getAnnualIncome(),
                a.getGstNumber(), a.getUdyamNumber(), a.getHasOffice(), a.getOfficeAreaSqft(), a.getHasVehicles(),
                a.getTwoWheelers(), a.getThreeWheelers(), a.getFourWheelers(), a.getStaffCount(), a.getReason(),
                a.getMobileVerifiedAt(), a.getCreatedAt(), a.getUpdatedAt(), a.getOwnership(), a.getLocationTier(), a.getBranchId(),
                branch == null ? null : branch.getBranchCode(), branch == null ? null : branch.getBranchName(),
                pins == null ? null : pins.stream().map(p -> new PartnerApplicationResponse.Pincode(p.getPincode(),
                        p.getArea(), p.getTaluka(), p.getDistrict(), p.getState(), p.getZone(), p.services(),
                        p.getFirstCutoffTime(), p.getSecondCutoffTime())).toList(),
                a.getAreaType(), a.getAreaType() == null ? null : a.getAreaType().suggestedTier(), a.getIndustryServed(),
                a.getNearestAirport(), a.getAirportDistanceKm(), a.getExistingTieUps(), a.getShipmentsPerDay(),
                a.getKeyShippers(), a.getMapLink(), a.getLeadSource(),
                a.getVehicleType(), a.getHasDrivingLicence(), a.getHasSmartphone(), a.getWorkType(), a.getCanStart(),
                a.getDesignation(), a.getGoodsType(), a.getUsualWeight(),
                a.getKind() == PartnerApplicationKind.BUSINESS_CLIENT ? a.clientServices() : null, a.getShipsTo());
    }

    static PartnerApplicationHistoryResponse toResponse(PartnerApplicationHistory h, String changedByName) {
        return new PartnerApplicationHistoryResponse(h.getId(), h.getAction(), h.getFromStatus(), h.getToStatus(), h.getNote(),
                h.getChangedByUserId(), changedByName, h.getCreatedAt());
    }
}
