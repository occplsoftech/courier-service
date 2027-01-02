package com.courier.modules.customerbilling.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The tax invoice's arithmetic and numbering, kept free of persistence so it can be tested on its own.
 *
 * <ul>
 *   <li>GST is what the bookings were charged; bookings without GST are taxed here: taxable value × GST %. When the customer (place of supply) is in the company's
 *       state it is CGST + SGST, half the rate each; otherwise IGST at the full rate. Additional charges carry no GST.
 *       The grand total is rounded to the rupee; the difference is the round-off.</li>
 *   <li>Final invoice numbers are {@code <FY>/<MON>/<nnn>}, e.g. {@code 2026-27/DEC/004}: one running number per financial
 *       year (April–March); the month is the invoice date's. Proformas are {@code PF/<FY>/<nnnn>}.</li>
 *   <li>A state's GST code comes from the first two digits of a GSTIN, else from the state's name.</li>
 * </ul>
 */
public final class InvoiceTax {

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final BigDecimal TWO = new BigDecimal("2");
    private static final Pattern SERIES = Pattern.compile("^(\\d{4})-(\\d{2})/([A-Za-z]{3})/(\\d{1,6})$");
    private static final String CANCELLED_MARK = " (cancelled";
    private static final Pattern GSTIN = Pattern.compile("^(\\d{2})[A-Z0-9]{13}$");

    private InvoiceTax() {
    }

    /** The invoice's tax figures. {@code intraState} = CGST + SGST; otherwise IGST. */
    public record Totals(BigDecimal taxable, BigDecimal expenses, BigDecimal gstPercent, boolean intraState,
                         BigDecimal cgst, BigDecimal sgst, BigDecimal igst, BigDecimal gst, BigDecimal roundOff,
                         BigDecimal grandTotal) {
    }

    /** GST on the whole taxable value: no booking on the invoice was charged GST. */
    public static Totals compute(BigDecimal taxable, BigDecimal expenses, BigDecimal gstPercent, boolean intraState) {
        return compute(taxable, BigDecimal.ZERO, taxable, expenses, gstPercent, intraState);
    }

    /**
     * {@code bookedGst} is the GST the bookings already carry, taken as it is; {@code untaxed} is the part of the taxable
     * value booked without GST, taxed here at {@code gstPercent}.
     */
    public static Totals compute(BigDecimal taxable, BigDecimal bookedGst, BigDecimal untaxed, BigDecimal expenses,
                                 BigDecimal gstPercent, boolean intraState) {
        BigDecimal base = money(taxable);
        BigDecimal extra = money(expenses);
        BigDecimal pct = gstPercent == null ? BigDecimal.ZERO : gstPercent.setScale(2, RoundingMode.HALF_UP);
        BigDecimal cgst = BigDecimal.ZERO.setScale(2), sgst = BigDecimal.ZERO.setScale(2), igst = BigDecimal.ZERO.setScale(2);
        BigDecimal due = (bookedGst == null ? BigDecimal.ZERO : bookedGst)
                .add(money(untaxed).multiply(pct).divide(HUNDRED, 4, RoundingMode.HALF_UP));
        if (intraState) {
            cgst = money(due.divide(TWO, 4, RoundingMode.HALF_UP));
            sgst = cgst;
        } else {
            igst = money(due);
        }
        BigDecimal gst = cgst.add(sgst).add(igst);
        BigDecimal gross = base.add(gst).add(extra);
        BigDecimal grand = gross.setScale(0, RoundingMode.HALF_UP).setScale(2);
        return new Totals(base, extra, pct, intraState, cgst, sgst, igst, gst, grand.subtract(gross), grand);
    }

    /** The financial year a date falls in, as {@code 2026-27} (April to March). */
    public static String financialYear(LocalDate date) {
        int start = date.getMonthValue() >= 4 ? date.getYear() : date.getYear() - 1;
        return "%d-%02d".formatted(start, (start + 1) % 100);
    }

    /** A series month's place in the financial year: APR 1 … MAR 12; 0 when there is none. */
    public static int monthInYear(String month) {
        if (month == null) {
            return 0;
        }
        for (java.time.Month m : java.time.Month.values()) {
            if (m.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).equalsIgnoreCase(month)) {
                return (m.getValue() + 8) % 12 + 1;
            }
        }
        return 0;
    }

    /** The month of the series, as the number spells it: JAN. */
    public static String month(LocalDate date) {
        return date.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH).toUpperCase(Locale.ROOT);
    }

    public static String finalNumber(String fy, LocalDate invoiceDate, int runningNo) {
        return fy + "/" + invoiceDate.getMonth().getDisplayName(TextStyle.SHORT, Locale.ENGLISH).toUpperCase(Locale.ROOT)
                + "/" + "%03d".formatted(runningNo);
    }

    public static String proformaNumber(String fy, long runningNo) {
        return "PF/%s/%04d".formatted(fy, runningNo);
    }

    /** How a cancelled final invoice is numbered once its own number is free again; {@code nth} time that number is cancelled. */
    public static String cancelledNumber(String number, int nth) {
        return number + (nth <= 1 ? CANCELLED_MARK + ")" : CANCELLED_MARK + " " + nth + ")");
    }

    /** The running number a cancelled invoice gave back; empty when the text is not a marked series number. */
    public static Optional<Integer> releasedNo(String marked) {
        int at = marked == null ? -1 : marked.indexOf(CANCELLED_MARK);
        return at < 0 ? Optional.empty() : parse(marked.substring(0, at)).map(Series::no);
    }

    /**
     * The next running number. A number given back by a cancelled invoice is taken again, the lowest first, but only within
     * the unbroken run up to the highest number: numbers below a jump (a series moved on to 105) stay unused.
     *
     * @param from the settings' next number, or 1
     */
    public static int nextNo(java.util.Collection<Integer> used, java.util.Collection<Integer> released, int from) {
        java.util.Set<Integer> held = new java.util.HashSet<>(used);
        java.util.Set<Integer> known = new java.util.HashSet<>(held);
        known.addAll(released);
        int highest = known.stream().mapToInt(Integer::intValue).max().orElse(0);
        if (from > highest + 1) {
            return from;
        }
        int next = highest + 1;
        for (int n = highest; n > 0 && known.contains(n); n--) {
            if (!held.contains(n)) {
                next = n;
            }
        }
        return next;
    }

    /** A final number typed on the proforma: its financial year and running number. */
    public record Series(String fy, String month, int no) {
    }

    /** Reads {@code 2026-27/DEC/105}; empty when the text does not follow the series pattern or the FY is not consecutive. */
    public static Optional<Series> parse(String number) {
        if (number == null) {
            return Optional.empty();
        }
        Matcher m = SERIES.matcher(number.trim());
        if (!m.matches()) {
            return Optional.empty();
        }
        int start = Integer.parseInt(m.group(1));
        if ((start + 1) % 100 != Integer.parseInt(m.group(2))) {
            return Optional.empty();
        }
        int no = Integer.parseInt(m.group(4));
        if (no <= 0) {
            return Optional.empty();
        }
        return Optional.of(new Series(m.group(1) + "-" + m.group(2), m.group(3).toUpperCase(Locale.ROOT), no));
    }

    /** The GST state code: the GSTIN's first two digits when it is a valid GSTIN, else the state's code by name. */
    public static String stateCode(String gstin, String stateName) {
        if (gstin != null) {
            Matcher m = GSTIN.matcher(gstin.trim().toUpperCase(Locale.ROOT));
            if (m.matches()) {
                return m.group(1);
            }
        }
        if (stateName == null || stateName.isBlank()) {
            return null;
        }
        return CODES.get(normalise(stateName));
    }

    /**
     * {@link #stateCode} as a MySQL expression over a GSTIN and a state name column, for reports that split the GST in SQL.
     */
    public static String stateCodeSql(String gstinColumn, String stateColumn) {
        // The columns differ in collation; MySQL refuses to match them until they share one.
        String gstin = "(CONVERT(" + gstinColumn + " USING utf8mb4) COLLATE utf8mb4_0900_ai_ci)";
        String stateName = "(CONVERT(" + stateColumn + " USING utf8mb4) COLLATE utf8mb4_0900_ai_ci)";
        StringBuilder names = new StringBuilder("CASE UPPER(REGEXP_REPLACE(REPLACE(" + stateName + ", '&', 'AND'), '[^A-Za-z]', ''))");
        new java.util.TreeMap<>(CODES).forEach((name, code) ->
                names.append(" WHEN '").append(name).append("' THEN '").append(code).append("'"));
        return "(CASE WHEN UPPER(TRIM(" + gstin + ")) REGEXP '^[0-9]{2}[A-Z0-9]{13}$' THEN LEFT(TRIM(" + gstin + "), 2) ELSE "
                + names + " END END)";
    }

    /** The state's name for a GST code (for "Place of supply"), or null. */
    public static String stateName(String code) {
        return code == null ? null : NAMES.get(code);
    }

    private static String normalise(String s) {
        return s.trim().toUpperCase(Locale.ROOT).replace("&", "AND").replaceAll("[^A-Z]", "");
    }

    private static BigDecimal money(BigDecimal v) {
        return v == null ? BigDecimal.ZERO.setScale(2) : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static final Map<String, String> NAMES = Map.ofEntries(
            Map.entry("01", "JAMMU AND KASHMIR"), Map.entry("02", "HIMACHAL PRADESH"), Map.entry("03", "PUNJAB"),
            Map.entry("04", "CHANDIGARH"), Map.entry("05", "UTTARAKHAND"), Map.entry("06", "HARYANA"),
            Map.entry("07", "DELHI"), Map.entry("08", "RAJASTHAN"), Map.entry("09", "UTTAR PRADESH"),
            Map.entry("10", "BIHAR"), Map.entry("11", "SIKKIM"), Map.entry("12", "ARUNACHAL PRADESH"),
            Map.entry("13", "NAGALAND"), Map.entry("14", "MANIPUR"), Map.entry("15", "MIZORAM"),
            Map.entry("16", "TRIPURA"), Map.entry("17", "MEGHALAYA"), Map.entry("18", "ASSAM"),
            Map.entry("19", "WEST BENGAL"), Map.entry("20", "JHARKHAND"), Map.entry("21", "ODISHA"),
            Map.entry("22", "CHHATTISGARH"), Map.entry("23", "MADHYA PRADESH"), Map.entry("24", "GUJARAT"),
            Map.entry("26", "DADRA AND NAGAR HAVELI AND DAMAN AND DIU"), Map.entry("27", "MAHARASHTRA"),
            Map.entry("29", "KARNATAKA"), Map.entry("30", "GOA"), Map.entry("31", "LAKSHADWEEP"),
            Map.entry("32", "KERALA"), Map.entry("33", "TAMIL NADU"), Map.entry("34", "PUDUCHERRY"),
            Map.entry("35", "ANDAMAN AND NICOBAR ISLANDS"), Map.entry("36", "TELANGANA"),
            Map.entry("37", "ANDHRA PRADESH"), Map.entry("38", "LADAKH"));

    private static final Map<String, String> CODES;

    static {
        Map<String, String> codes = new java.util.HashMap<>();
        NAMES.forEach((code, name) -> codes.put(normalise(name), code));
        codes.put(normalise("Orissa"), "21");
        codes.put(normalise("Pondicherry"), "34");
        codes.put(normalise("Uttaranchal"), "05");
        codes.put(normalise("New Delhi"), "07");
        codes.put(normalise("NCT of Delhi"), "07");
        codes.put(normalise("Jammu & Kashmir"), "01");
        codes.put(normalise("Daman and Diu"), "26");
        codes.put(normalise("Dadra and Nagar Haveli"), "26");
        codes.put(normalise("Andaman & Nicobar"), "35");
        codes.put(normalise("MH"), "27");
        CODES = Map.copyOf(codes);
    }
}
