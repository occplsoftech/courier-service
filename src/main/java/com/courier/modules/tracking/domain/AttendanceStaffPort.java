package com.courier.modules.tracking.domain;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Who the company's staff are. Customers, platform staff and everyone placed at a vendor are never returned. */
public interface AttendanceStaffPort {

    /**
     * @param placeId    branch, else hub; null = head office
     * @param active     may sign in
     * @param status     the account's status, for the report
     * @param countFrom  joining date or the day the account was made, whichever is later
     * @param shiftStart own shift start; null = the company's
     * @param shiftEnd   own shift end; null = the company's
     * @param weeklyOff  own weekly off; null = the company's, empty = none
     */
    record Person(UUID id, String name, String employeeId, UUID placeId, String placeName, UUID departmentId,
                  String department, String designation, boolean active, String status, String manager,
                  LocalDate countFrom, LocalTime shiftStart, LocalTime shiftEnd, Set<DayOfWeek> weeklyOff) {
    }

    /** Everyone not deleted, whatever their status, placed at {@code placeId} (null = the whole company); by place, then name. */
    List<Person> staff(UUID companyId, UUID placeId);

    Optional<Person> person(UUID companyId, UUID userId);

    /** The caller's own place, also for someone who is not staff by the rule above. */
    Optional<UUID> placeOf(UUID companyId, UUID userId);

    String companyName(UUID companyId);

    /** Each null = the company's; an empty {@code weeklyOff} = no weekly off. */
    void setShift(UUID companyId, UUID userId, LocalTime shiftStart, LocalTime shiftEnd, Set<DayOfWeek> weeklyOff);
}
