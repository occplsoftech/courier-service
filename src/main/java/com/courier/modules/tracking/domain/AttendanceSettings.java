package com.courier.modules.tracking.domain;

import com.courier.shared.domain.CompanyOwnedEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Filter;
import org.hibernate.annotations.SQLRestriction;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

/** A company's shift start and weekly off. A company without a row has the defaults below. */
@Entity
@Getter
@Setter
@NoArgsConstructor
@Table(name = "attendance_settings")
@Filter(name = CompanyOwnedEntity.COMPANY_FILTER, condition = "company_id = :companyId")
@SQLRestriction("deleted = false")
public class AttendanceSettings extends CompanyOwnedEntity {

    @Column(name = "shift_start", nullable = false)
    private LocalTime shiftStart = LocalTime.of(9, 0);

    /** Not after {@code shiftStart} = the next day. */
    @Column(name = "shift_end", nullable = false)
    private LocalTime shiftEnd = LocalTime.of(18, 0);

    /** {@link DayOfWeek} names, comma separated. */
    @Column(name = "weekly_off", nullable = false, length = 80)
    private String weeklyOff = DayOfWeek.SUNDAY.name();

    /** Nobody is absent before this day; null = from the day their account was made. */
    @Column(name = "count_from")
    private LocalDate countFrom;

    public Set<DayOfWeek> weeklyOffDays() {
        return days(weeklyOff);
    }

    public void setWeeklyOffDays(Collection<DayOfWeek> days) {
        weeklyOff = days(days);
    }

    /** {@link DayOfWeek} names, comma separated, as stored here and on a person; "" = none. */
    public static Set<DayOfWeek> days(String stored) {
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (String d : stored.split(",")) {
            if (!d.isBlank()) {
                days.add(DayOfWeek.valueOf(d.trim()));
            }
        }
        return days;
    }

    public static String days(Collection<DayOfWeek> days) {
        return days.stream().distinct().sorted().map(DayOfWeek::name).collect(Collectors.joining(","));
    }
}
