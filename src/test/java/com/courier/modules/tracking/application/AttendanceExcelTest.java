package com.courier.modules.tracking.application;

import com.courier.modules.tracking.application.AttendanceCalculator.Mark;
import com.courier.modules.tracking.application.AttendanceCalculator.Rules;
import com.courier.modules.tracking.application.AttendanceService.Line;
import com.courier.modules.tracking.domain.AttendanceStaffPort.Person;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AttendanceExcelTest {

    private static final LocalDate FRI = LocalDate.of(2026, 12, 4);
    private static final Rules RULES = new Rules(LocalTime.of(9, 0), LocalTime.of(18, 0), Set.of(DayOfWeek.SUNDAY),
            LocalDate.of(2026, 1, 1));

    private static Line line(String name, Mark... marks) {
        Person p = new Person(UUID.randomUUID(), name, "R03", UUID.randomUUID(), "Shaniwar Peth", null, "Delivery boys", null,
                true, "ACTIVE", "Gitesh", LocalDate.of(2026, 1, 1), null, null, null);
        return new Line(p, AttendanceCalculator.day(FRI, FRI.plusDays(4), List.of(marks), RULES));
    }

    private static Mark mark(String in, String out, boolean auto, Integer metres, Integer waiting) {
        return new Mark(UUID.randomUUID(), Instant.parse(in), Instant.parse(out), auto, "In place", "Out place", metres, waiting);
    }

    private static List<String> cells(Row row) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < row.getLastCellNum(); i++) {
            out.add(new DataFormatter().formatCellValue(row.getCell(i)));
        }
        return out;
    }

    @Test
    void bothSheetsReadLikeTheSampleReport() throws Exception {
        byte[] file = AttendanceExcel.write("OCCPL LOGISTICS PRIVATE LIMITED", List.of(
                line("Rohit", mark("2026-12-04T05:00:27Z", "2026-12-04T14:25:27Z", false, 20_700, 28_260)),
                line("Absent"),
                line("Twice", mark("2026-12-04T03:30:00Z", "2026-12-04T07:30:00Z", false, null, null),
                        mark("2026-12-04T08:30:00Z", "2026-12-05T00:30:00Z", true, null, null))));
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(file))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(2);
            Sheet a = wb.getSheet("Attendance");
            assertThat(cells(a.getRow(0)).get(0)).isEqualTo("OCCPL LOGISTICS PRIVATE LIMITED");
            assertThat(String.join("|", cells(a.getRow(1)))).isEqualTo("S.No|Date|Branch|Emp ID|Department|Designation|Name|"
                    + "Employee Status|Name of reporting manager|Attendance|Sessions|Checkins|In Time|Out Time|Working Hours|"
                    + "Late Time|Early Going|Overtime|Total Waiting Time|Distance Travelled (km)");
            assertThat(String.join("|", cells(a.getRow(2)))).isEqualTo("1|04-12-2026|Shaniwar Peth|R03|Delivery boys|-|Rohit|"
                    + "Active|Gitesh|P|1|1|10:30 AM|07:55 PM|9hrs 25m|1hr 30m|-|1hr 55m|7hrs 51m|20.7");
            assertThat(String.join("|", cells(a.getRow(3)))).endsWith("|A|0|0|-|-|-|-|-|-|-|-");
            assertThat(String.join("|", cells(a.getRow(4)))).endsWith("|P|2|2|09:00 AM|-|4hrs|-|-|-|-|-");

            Sheet d = wb.getSheet("Detailed Report");
            assertThat(String.join("|", cells(d.getRow(1)))).isEqualTo("S.No|Date|Branch|Emp ID|Department|Designation|Name|"
                    + "Employee Status|Attendance|Checkins|Login Time|Login Location|Logout Time|Logout Location|Checkin Time|"
                    + "Checkin Location|Checkin Notes|Checkout Time|Checkout Location|Checkout Notes");
            assertThat(String.join("|", cells(d.getRow(2)))).endsWith("|P|1|10:30 AM|In place|07:55 PM|Out place|"
                    + "04 Dec 2026 10:30:27 AM|In place||04 Dec 2026 07:55:27 PM|Out place");
            assertThat(cells(d.getRow(3))).hasSize(14);
            assertThat(d.getLastRowNum()).isEqualTo(5);
            assertThat(String.join("|", cells(d.getRow(5)))).endsWith("|04 Dec 2026 02:00:00 PM|In place||||Not marked out");
        }
    }

    @Test
    void durations() {
        assertThat(AttendanceExcel.duration(9 * 3600L + 25 * 60)).isEqualTo("9hrs 25m");
        assertThat(AttendanceExcel.duration(5400L)).isEqualTo("1hr 30m");
        assertThat(AttendanceExcel.duration(8 * 3600L)).isEqualTo("8hrs");
        assertThat(AttendanceExcel.duration(1200L)).isEqualTo("20m");
        assertThat(AttendanceExcel.duration(0L)).isEqualTo("0m");
        assertThat(AttendanceExcel.duration(null)).isNull();
    }

    @Test
    void fileNameHasTheDays() {
        assertThat(AttendanceExcel.fileName(FRI, FRI)).isEqualTo("Attendance Report-04-Dec-2026.xlsx");
        assertThat(AttendanceExcel.fileName(FRI, FRI.plusDays(1))).isEqualTo("Attendance Report-04-Dec-2026 to 05-Dec-2026.xlsx");
    }
}
