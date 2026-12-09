package com.courier.modules.tracking.application;

import com.courier.modules.tracking.application.AttendanceCalculator.Day;
import com.courier.modules.tracking.application.AttendanceCalculator.Mark;
import com.courier.modules.tracking.application.AttendanceCalculator.Status;
import com.courier.modules.tracking.application.AttendanceService.Line;
import com.courier.modules.tracking.domain.AttendanceStaffPort.Person;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

/** The Daily Attendance Report: the two sheets, columns and wording the company already works with. */
public final class AttendanceExcel {

    static final List<String> ATTENDANCE = List.of("S.No", "Date", "Branch", "Emp ID", "Department", "Designation", "Name",
            "Employee Status", "Name of reporting manager", "Attendance", "Sessions", "Checkins", "In Time", "Out Time",
            "Working Hours", "Late Time", "Early Going", "Overtime", "Total Waiting Time", "Distance Travelled (km)");
    static final List<String> DETAILED = List.of("S.No", "Date", "Branch", "Emp ID", "Department", "Designation", "Name",
            "Employee Status", "Attendance", "Checkins", "Login Time", "Login Location", "Logout Time", "Logout Location",
            "Checkin Time", "Checkin Location", "Checkin Notes", "Checkout Time", "Checkout Location", "Checkout Notes");
    static final String NOT_MARKED_OUT = "Not marked out";

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final DateTimeFormatter TIME = in("hh:mm a");
    private static final DateTimeFormatter MOMENT = in("dd MMM yyyy hh:mm:ss a");
    private static final DateTimeFormatter FILE = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH);

    private AttendanceExcel() {
    }

    public static String fileName(LocalDate from, LocalDate to) {
        return "Attendance Report-" + FILE.format(from) + (from.equals(to) ? "" : " to " + FILE.format(to)) + ".xlsx";
    }

    public static byte[] write(String company, List<Line> lines) {
        try (SXSSFWorkbook wb = new SXSSFWorkbook(200); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet summary = sheet(wb, "Attendance", company, ATTENDANCE);
            Sheet detailed = sheet(wb, "Detailed Report", company, DETAILED);
            int no = 0;
            int d = 2;
            for (Line l : lines) {
                no++;
                summaryRow(summary.createRow(no + 1), no, l);
                if (l.day().marks().isEmpty()) {
                    detailedRow(detailed.createRow(d++), no, l, null);
                }
                for (Mark m : l.day().marks()) {
                    detailedRow(detailed.createRow(d++), no, l, m);
                }
            }
            summary.setAutoFilter(new CellRangeAddress(1, Math.max(1, no + 1), 0, ATTENDANCE.size() - 1));
            detailed.setAutoFilter(new CellRangeAddress(1, Math.max(1, d - 1), 0, DETAILED.size() - 1));
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void summaryRow(Row row, int no, Line l) {
        Person p = l.person();
        Day d = l.day();
        int c = person(row, no, l);
        c = text(row, c, p.manager());
        c = text(row, c, code(d.status()));
        c = number(row, c, d.marks().size());
        c = number(row, c, d.marks().size());
        c = text(row, c, time(d.firstIn()));
        c = text(row, c, time(d.lastOut()));
        c = text(row, c, duration(d.workedSeconds()));
        c = text(row, c, duration(d.lateSeconds()));
        c = text(row, c, duration(d.earlySeconds()));
        c = text(row, c, duration(d.overtimeSeconds()));
        c = text(row, c, d.waitingSeconds() == null ? null : duration(d.waitingSeconds().longValue()));
        if (d.distanceM() == null) {
            text(row, c, null);
        } else {
            number(row, c, AttendanceService.km(d.distanceM()).doubleValue());
        }
    }

    /** @param m one In/Out of the day; null when there was none */
    private static void detailedRow(Row row, int no, Line l, Mark m) {
        Day d = l.day();
        int c = person(row, no, l);
        c = text(row, c, code(d.status()));
        c = number(row, c, d.marks().size());
        Mark first = d.marks().isEmpty() ? null : d.marks().get(0);
        Mark last = d.marks().isEmpty() ? null : d.marks().get(d.marks().size() - 1);
        c = text(row, c, time(d.firstIn()));
        c = text(row, c, first == null ? null : first.inPlace());
        c = text(row, c, time(d.lastOut()));
        c = text(row, c, last == null || last.realOut() == null ? null : last.outPlace());
        if (m == null) {
            return;
        }
        c = text(row, c, MOMENT.format(m.in()));
        c = text(row, c, m.inPlace());
        c++; // Checkin Notes
        if (m.realOut() != null) {
            c = text(row, c, MOMENT.format(m.out()));
            text(row, c, m.outPlace());
        } else if (m.auto()) {
            text(row, c + 2, NOT_MARKED_OUT);
        }
    }

    private static int person(Row row, int no, Line l) {
        Person p = l.person();
        int c = number(row, 0, no);
        c = text(row, c, DATE.format(l.day().date()));
        c = text(row, c, p.placeName());
        c = text(row, c, p.employeeId());
        c = text(row, c, p.department());
        c = text(row, c, p.designation());
        c = text(row, c, p.name());
        return text(row, c, p.status().charAt(0) + p.status().substring(1).toLowerCase(Locale.ROOT));
    }

    static String code(Status s) {
        return switch (s) {
            case PRESENT -> "P";
            case ABSENT -> "A";
            case WEEKLY_OFF -> "WO";
            case NONE -> null;
        };
    }

    /** "9hrs 25m", "1hr 30m", "8hrs", "20m"; null for null. */
    static String duration(Long seconds) {
        if (seconds == null) {
            return null;
        }
        long hours = seconds / 3600;
        long minutes = seconds % 3600 / 60;
        String h = hours == 0 ? "" : hours + (hours == 1 ? "hr" : "hrs");
        return hours > 0 && minutes == 0 ? h : (h + " " + minutes + "m").trim();
    }

    private static String time(Instant at) {
        return at == null ? null : TIME.format(at);
    }

    private static DateTimeFormatter in(String pattern) {
        // Locale.ENGLISH: "AM", not the "am" of some Indian locales.
        return DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).withZone(AttendanceCalculator.INDIA);
    }

    private static int text(Row row, int column, String value) {
        row.createCell(column).setCellValue(value == null || value.isBlank() ? "-" : value);
        return column + 1;
    }

    private static int number(Row row, int column, double value) {
        row.createCell(column).setCellValue(value);
        return column + 1;
    }

    private static Sheet sheet(SXSSFWorkbook wb, String name, String company, List<String> headers) {
        Sheet sheet = wb.createSheet(name);
        Font bold = wb.createFont();
        bold.setBold(true);
        CellStyle title = wb.createCellStyle();
        title.setFont(bold);
        title.setAlignment(HorizontalAlignment.CENTER);
        CellStyle head = wb.createCellStyle();
        head.setFont(bold);
        head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
        head.setFillPattern(FillPatternType.SOLID_FOREGROUND);

        Cell t = sheet.createRow(0).createCell(0);
        t.setCellValue(company);
        t.setCellStyle(title);
        sheet.addMergedRegion(new CellRangeAddress(0, 0, 0, headers.size() - 1));
        Row row = sheet.createRow(1);
        for (int i = 0; i < headers.size(); i++) {
            Cell c = row.createCell(i);
            c.setCellValue(headers.get(i));
            c.setCellStyle(head);
            sheet.setColumnWidth(i, 256 * (headers.get(i).endsWith("Location") ? 45 : Math.max(12, headers.get(i).length() + 4)));
        }
        sheet.createFreezePane(0, 2);
        return sheet;
    }
}
