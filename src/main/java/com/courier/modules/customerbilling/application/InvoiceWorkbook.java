package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.application.CustomerBillingService.InvoiceView;
import com.courier.modules.customerbilling.application.CustomerBillingService.Issuer;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import com.courier.modules.customerbilling.domain.CustomerInvoicePayment;
import com.courier.modules.customerbilling.domain.InvoiceStatus;
import com.courier.modules.shipment.domain.DestinationCity;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.PrintSetup;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.util.Units;
import org.apache.poi.xssf.usermodel.XSSFClientAnchor;
import org.apache.poi.xssf.usermodel.XSSFDrawing;
import org.apache.poi.xssf.usermodel.XSSFFont;
import org.apache.poi.xssf.usermodel.XSSFPicture;
import org.apache.poi.xssf.usermodel.XSSFRichTextString;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * One proforma or invoice as an Excel file, in the owner's own bill format ("HK DATA HAFFKINE FINAL.xlsx", 2027-01-02): one
 * sheet with the company and customer boxes, bank details beside the summary of freight, the amount in words, signatures, then a
 * row per shipment, the totals and the terms. The figures are those of the printed bill. Amounts, weights and booking dates are
 * real numbers and dates; numbers that are names (GSTIN, account, AWB no.) are text, so Excel never turns them into 4.00203E+12.
 */
public final class InvoiceWorkbook {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd-MM-yyyy");
    private static final String PLAIN = "0.00";
    private static final String GROUPED = "#,##0.00";

    /** The shipment columns; the boxes above them are merged over the same nine. */
    private static final String[] HEAD = {"SR", "DATE", "AWB NO", "Consignee", "TO", "Weight", "No of Boxes", "FREIGHT CH.", "SUBTOTAL"};
    private static final int[] WIDTHS = {6, 12, 18, 42, 20, 10, 12, 14, 14};
    private static final int LAST = HEAD.length - 1;
    private static final float LINE = 11.5f;

    /** The charges beside freight, fuel and docket; each has its own line in the summary when it was charged. */
    private static final Map<String, Function<CustomerInvoiceLine, BigDecimal>> OTHER = new LinkedHashMap<>();

    static {
        OTHER.put("Mathadi", CustomerInvoiceLine::getMathadiCharge);
        OTHER.put("Packing", CustomerInvoiceLine::getPackingCharge);
        OTHER.put("FOV", CustomerInvoiceLine::getFovCharge);
        OTHER.put("ODA", CustomerInvoiceLine::getOdaCharge);
        OTHER.put("Other", CustomerInvoiceLine::getOtherCharge);
    }

    private final XSSFWorkbook wb;
    private final Sheet s;
    private final Map<String, CellStyle> styles = new HashMap<>();
    private final XSSFFont plainFont;
    private final XSSFFont boldFont;
    private int next;

    private InvoiceWorkbook(XSSFWorkbook wb) {
        this.wb = wb;
        this.s = wb.createSheet("Invoice");
        plainFont = font(8, false);
        boldFont = font(8, true);
    }

    public static byte[] of(InvoiceView view) {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            new InvoiceWorkbook(wb).write(view);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("The invoice file could not be written.", e);
        }
    }

    /** "2026-27/DEC/105" as a file name: 2026-27-DEC-105.xlsx. */
    public static String fileName(CustomerInvoice invoice) {
        return invoice.getInvoiceNumber().replaceAll("[^A-Za-z0-9-]+", "-") + ".xlsx";
    }

    private void write(InvoiceView v) {
        for (int c = 0; c < WIDTHS.length; c++) {
            s.setColumnWidth(c, WIDTHS[c] * 256);
        }
        Issuer co = v.issuer() != null ? v.issuer()
                : new Issuer(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, List.of());
        company(co);
        parties(v, co);
        summary(v, co);
        signatures(co);
        int header = shipments(v.lines(), co);
        terms(co);
        frame();
        page(header);
    }

    // ------------------------------------------------------------------ the boxes

    private void company(Issuer co) {
        int top = rows(4, 17);
        boolean logo = picture(co.logoDataUrl(), 0, 2, top, 4);
        box(top, top + 3, 0, 2, logo ? null : text("*" + or(co.name())), style(12, false, HorizontalAlignment.CENTER, null));
        XSSFRichTextString about = text("*" + or(co.name()), "\n*Address : ", or(co.address()), "\n*GSTIN : " + or(co.gstNumber()));
        box(top, top + 3, 3, 3, about, left());
        String[][] facts = {{"STATE", DestinationCity.spelled(or(co.state()))}, {"STATE CODE", co.stateCode()},
                {"PAN NO", co.panNumber()}, {"MSME REG NO.", co.msmeRegNo()}};
        for (int n = 0; n < facts.length; n++) {
            box(top + n, top + n, 4, 5, text("*" + facts[n][0]), left());
            box(top + n, top + n, 6, LAST, text(or(facts[n][1])), left());
        }
        fit(top, 4, about, 3, 3);
    }

    private void parties(InvoiceView v, Issuer co) {
        CustomerInvoice i = v.invoice();
        var c = v.customer();
        boolean proforma = !i.isApproved();
        int title = rows(1, 22);
        box(title, title, 0, LAST, text((proforma ? "PROFORMA INVOICE" : "TAX INVOICE")
                + (i.getStatus() == InvoiceStatus.CANCELLED ? " (CANCELLED)" : "")), style(14, true, HorizontalAlignment.CENTER, null));

        int top = rows(6, 15);
        XSSFRichTextString who = text("*Customer Name & Address :", "\n*" + or(c.name()), "\n*Address : ", or(c.billingAddress()),
                "\n*GSTIN : " + or(c.gstNumber()));
        box(top, top + 5, 0, 2, who, left());
        Object[][] facts = {
                {"Customer A/C. : ", c.code(), "PO Number : ", i.getPoNumber()},
                {proforma ? "Proforma No. : " : "Invoice No. : ", i.getInvoiceNumber(), "RCM Applicable : ", "No"},
                {"Invoice Date : ", i.getInvoiceDate(), "SAC/HSN Code : ", co.sacCode()},
                {"Service Period : ", day(i.getPeriodFrom()) + " to " + day(i.getPeriodTo()), "Description of Service : ", co.serviceDescription()},
                {"Credit Period : ", i.getCreditDays() + (i.getCreditDays() == 1 ? " Day" : " Days"), "State Code : ", i.getSupplyStateCode()},
                {"Due Date : ", i.dueDate(), "Place of Supply : ",
                        DestinationCity.spelled(or(i.getSupplyState() != null ? i.getSupplyState() : c.billingState()))}};
        for (int n = 0; n < facts.length; n++) {
            box(top + n, top + n, 3, 3, text("*" + facts[n][0], shown(facts[n][1])), left());
            XSSFRichTextString right = text("*" + facts[n][2], shown(facts[n][3]));
            box(top + n, top + n, 4, 5, right, left());
            fit(top + n, 1, right, 4, 5);
        }
        box(top, top, 6, LAST, text("*PO date : ", day(i.getPoDate())), left());
        box(top + 1, top + 5, 6, LAST, text("*Vendor Code. : ", or(i.getVendorCode())), left());
        fit(top, 6, who, 0, 2);

        int irn = rows(2, 14);
        box(irn, irn, 0, LAST, text("*IRN No: ", or(i.getIrn())), left());
        box(irn + 1, irn + 1, 0, 3, text("*Ack No.: ", or(i.getAckNo())), left());
        box(irn + 1, irn + 1, 4, LAST, text("*Ack Date: ", day(i.getAckDate())), left());
    }

    /** One line of "Summary of Freight". */
    private record Charge(String label, BigDecimal amount, boolean strong) {
    }

    private void summary(InvoiceView v, Issuer co) {
        CustomerInvoice i = v.invoice();
        List<CustomerInvoiceLine> lines = v.lines();
        BigDecimal fuel = sum(lines, CustomerInvoiceLine::getFuelCharge);
        BigDecimal docket = sum(lines, CustomerInvoiceLine::getDocketCharge);
        boolean split = i.getTaxableAmount() != null;
        BigDecimal taxable = split ? i.getTaxableAmount() : sum(lines, InvoiceWorkbook::taxable);
        BigDecimal extra = split ? nz(i.getExpenseAmount()) : sum(lines, CustomerInvoiceLine::getExpenseAmount);

        List<Charge> charges = new ArrayList<>();
        // The rest of the taxable amount, so the lines above the sub total always add up to it.
        charges.add(new Charge("Total", sum(lines, InvoiceWorkbook::otherCharges).add(fuel).add(docket).negate().add(taxable), true));
        charges.add(new Charge("Fuel Surcharge", fuel, false));
        charges.add(new Charge("Total AWB Charges :", docket, false));
        OTHER.forEach((label, value) -> {
            BigDecimal amount = sum(lines, value);
            if (amount.signum() != 0) {
                charges.add(new Charge(label, amount, false));
            }
        });
        charges.add(new Charge("Sub Total (Taxable Amount)", taxable, true));
        if (split) {
            BigDecimal pct = nz(i.getGstPercent());
            String half = percent(pct.divide(BigDecimal.valueOf(2)));
            charges.add(new Charge("CGST TAX - " + half + "%", nz(i.getCgstAmount()), false));
            charges.add(new Charge("SGST TAX - " + half + "%", nz(i.getSgstAmount()), false));
            charges.add(new Charge("IGST TAX - " + percent(pct) + "%", nz(i.getIgstAmount()), false));
            charges.add(new Charge("Total GST", nz(i.getGstAmount()), true));
        } else {
            // Raised before GST was worked out on the invoice: the bookings' own GST, as the printed bill shows it.
            charges.add(new Charge("GST (As Booked)", nz(i.getGstAmount()), true));
        }
        if (extra.signum() != 0) {
            charges.add(new Charge("Additional Charges (No GST)", extra, false));
        }
        if (split) {
            charges.add(new Charge("Round Off", nz(i.getRoundOff()), false));
        }

        int head = rows(1, 18);
        box(head, head, 0, 3, text("Summary(Booking Consignment)"), style(11, true, HorizontalAlignment.CENTER, null));
        box(head, head, 4, LAST, text("Summary of Freight"), style(11, true, HorizontalAlignment.CENTER, null));
        List<Charge> paid = received(v);
        int top = rows(charges.size() + 2 + paid.size(), 14);
        int end = top + charges.size() + 1;
        int bottom = end + paid.size();
        box(top, bottom, 0, 3, text("*Bank Details :", "\n*A/C No. : ", or(co.bankAccountNo()), "\n*IFSC : ", or(co.bankIfsc()),
                "\n*Bank : ", or(co.bankName()), "\n*Branch : ", or(co.bankBranch())), left());
        box(top, top, 4, LAST, text("Final Charges"), style(9, true, HorizontalAlignment.CENTER, null));
        int at = top;
        for (Charge c : charges) {
            charge(++at, c);
        }
        s.getRow(end).setHeightInPoints(18);
        box(end, end, 4, 6, text("Grand Total"), style(11, true, HorizontalAlignment.LEFT, null));
        box(end, end, 7, LAST, i.getTotalAmount(), style(11, true, HorizontalAlignment.RIGHT, GROUPED));
        at = end;
        for (Charge c : paid) {
            charge(++at, c);
        }
        byte[] qr = qr(i.getSignedQr());
        if (qr != null) {
            place(qr, true, 3, 3, top, bottom - top + 1, 16);
        }
        int words = rows(1, 20);
        box(words, words, 0, LAST, text("*Rupees : " + AmountInWords.of(nz(i.getTotalAmount()))), left());
    }

    private void charge(int at, Charge c) {
        XSSFRichTextString label = text("*" + c.label());
        box(at, at, 4, 6, label, left());
        box(at, at, 7, LAST, c.amount(), style(8, c.strong(), HorizontalAlignment.RIGHT, GROUPED));
        fit(at, 1, label, 4, 6);
    }

    /** What was paid, below the grand total: at booking, each receipt, and what is still owed. Nothing paid: no lines. */
    private static List<Charge> received(InvoiceView v) {
        List<Charge> out = new ArrayList<>();
        if (nz(v.invoice().getPrepaidAmount()).signum() != 0) {
            out.add(new Charge("Paid at Booking", v.invoice().getPrepaidAmount(), false));
        }
        for (CustomerInvoicePayment p : v.payments()) {
            String method = p.getMethod().name();
            out.add(new Charge("Received " + day(p.getPaidOn()) + ", "
                    + (method.length() <= 3 ? method : DestinationCity.spelled(method.replace('_', ' ')))
                    + (p.getReference() == null ? "" : " " + p.getReference()), p.getAmount(), false));
        }
        if (!out.isEmpty()) {
            out.add(new Charge("Balance Due", v.invoice().getStatus() == InvoiceStatus.CANCELLED ? BigDecimal.ZERO : v.balance(), true));
        }
        return out;
    }

    /** The e-invoice QR code of the portal's signed text as a PNG; null without one, or when it is too long for a QR code. */
    private static byte[] qr(String signed) {
        if (signed == null || signed.isBlank()) {
            return null;
        }
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            // Size 0: one pixel a module; four make it sharp when printed.
            var hints = Map.of(EncodeHintType.MARGIN, 2, EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.L);
            int modules = new QRCodeWriter().encode(signed, BarcodeFormat.QR_CODE, 0, 0, hints).getWidth();
            MatrixToImageWriter.writeToStream(new QRCodeWriter().encode(signed, BarcodeFormat.QR_CODE, modules * 4, modules * 4, hints), "png", out);
            return out.toByteArray();
        } catch (WriterException | IOException | IllegalArgumentException e) {
            return null;
        }
    }

    private void signatures(Issuer co) {
        int top = rows(1, 112);
        box(top, top, 0, 3, text("*Registered Office :", "\n*" + or(co.name()), "\n*Address : ", or(co.address()),
                "\n*GST NO : ", or(co.gstNumber())), left());
        box(top, top, 4, 5, text("*RECEIVER'S SEAL & SIGNATURE"), left());
        box(top, top, 6, LAST, text("*For " + or(co.name()) + " :", "\nAUTHORISED SIGNATURE"), style(8, false, HorizontalAlignment.CENTER, null));
        picture(co.stampDataUrl(), 6, LAST, top, 1);
        StringBuilder contact = new StringBuilder("Tel # : " + or(co.phone()));
        if (co.email() != null) {
            contact.append(" | Email Id : ").append(co.email());
        }
        if (co.website() != null) {
            contact.append(" | Website : ").append(co.website());
        }
        int tel = rows(1, 18);
        box(tel, tel, 0, LAST, text("*" + contact), style(8, false, HorizontalAlignment.CENTER, null));
    }

    // ------------------------------------------------------------------ the shipments

    /** Writes the shipments and their totals; returns the row of the column headings. */
    private int shipments(List<CustomerInvoiceLine> lines, Issuer co) {
        int name = rows(1, 18);
        box(name, name, 0, LAST, text(or(co.name())), style(12, true, HorizontalAlignment.CENTER, null));
        int head = rows(1, 14);
        for (int c = 0; c <= LAST; c++) {
            put(head, c, HEAD[c], style(8, true, HorizontalAlignment.CENTER, null));
        }
        CellStyle centre = style(8, false, HorizontalAlignment.CENTER, null);
        CellStyle money = style(8, false, HorizontalAlignment.RIGHT, PLAIN);
        int n = 0;
        for (CustomerInvoiceLine l : lines) {
            int r = rows(1, 13);
            put(r, 0, ++n, centre);
            put(r, 1, l.getBookingDate(), style(8, false, HorizontalAlignment.CENTER, "dd-mm-yyyy"));
            put(r, 2, l.getShipmentNumber(), centre);
            put(r, 3, l.getConsignee(), centre);
            put(r, 4, destination(l), centre);
            put(r, 5, l.getActualWeight(), style(8, false, HorizontalAlignment.CENTER, "General"));
            put(r, 6, l.getQuantity(), centre);
            put(r, 7, freight(l), money);
            put(r, 8, taxable(l), money);
            fit(r, 1, text(or(l.getConsignee())), 3, 3);
            fit(r, 1, text(or(destination(l))), 4, 4);
        }
        int total = rows(1, 15);
        box(total, total, 0, 4, text("TOTAL"), style(8, true, HorizontalAlignment.RIGHT, null));
        List<Function<CustomerInvoiceLine, BigDecimal>> sums = List.of(CustomerInvoiceLine::getActualWeight,
                l -> BigDecimal.valueOf(l.getQuantity()), InvoiceWorkbook::freight, InvoiceWorkbook::taxable);
        for (int k = 0; k < sums.size(); k++) {
            int column = 5 + k;
            put(total, column, sum(lines, sums.get(k)), k < 2 ? style(8, true, HorizontalAlignment.CENTER, "#,##0.###")
                    : style(8, true, HorizontalAlignment.RIGHT, GROUPED));
            if (!lines.isEmpty()) {
                // A live total, as in the owner's file; the value just written stays as its saved result.
                char letter = (char) ('A' + column);
                s.getRow(total).getCell(column).setCellFormula("SUM(" + letter + (head + 2) + ":" + letter + total + ")");
            }
        }
        wb.getCreationHelper().createFormulaEvaluator().evaluateAll();
        return head;
    }

    private void terms(Issuer co) {
        List<String> terms = co.terms() == null ? List.of() : co.terms();
        if (terms.isEmpty()) {
            return;
        }
        StringBuilder all = new StringBuilder();
        for (int n = 0; n < terms.size(); n++) {
            all.append('\n').append(n + 1).append(". ").append(terms.get(n));
        }
        int at = rows(1, 20);
        XSSFRichTextString t = text("*TERMS & CONDITIONS :", all.toString());
        box(at, at, 0, LAST, t, left());
        fit(at, 1, t, 0, LAST);
    }

    /** Closes the heavy line around the whole bill; its other three sides are drawn as the cells are written. */
    private void frame() {
        for (Cell c : s.getRow(next - 1)) {
            c.setCellStyle(edge(c.getCellStyle(), "bottom"));
        }
    }

    /** The style with a heavy line on one side. */
    private CellStyle edge(CellStyle from, String side) {
        return styles.computeIfAbsent(from.getIndex() + "|" + side, k -> {
            CellStyle st = wb.createCellStyle();
            st.cloneStyleFrom(from);
            switch (side) {
                case "top" -> st.setBorderTop(BorderStyle.MEDIUM);
                case "bottom" -> st.setBorderBottom(BorderStyle.MEDIUM);
                case "left" -> st.setBorderLeft(BorderStyle.MEDIUM);
                default -> st.setBorderRight(BorderStyle.MEDIUM);
            }
            return st;
        });
    }

    private void page(int header) {
        s.setDisplayGridlines(false);
        s.setFitToPage(true);
        s.setHorizontallyCenter(true);
        PrintSetup p = s.getPrintSetup();
        p.setPaperSize(PrintSetup.A4_PAPERSIZE);
        p.setFitWidth((short) 1);
        p.setFitHeight((short) 0);
        s.setMargin(org.apache.poi.ss.usermodel.PageMargin.LEFT, 0.3);
        s.setMargin(org.apache.poi.ss.usermodel.PageMargin.RIGHT, 0.3);
        s.setMargin(org.apache.poi.ss.usermodel.PageMargin.TOP, 0.4);
        s.setMargin(org.apache.poi.ss.usermodel.PageMargin.BOTTOM, 0.4);
        // The shipment list starts on its own page, like the printed bill, and its headings repeat.
        s.setRowBreak(header - 2);
        s.setRepeatingRows(new CellRangeAddress(header, header, -1, -1));
    }

    // ------------------------------------------------------------------ figures

    /** The city alone, as the printed bill: "HATTE GALLI, LATUR" is Latur. Without a 6-digit pincode it is "city, country": whole. */
    private static String destination(CustomerInvoiceLine l) {
        String city = l.getDestinationCity();
        if (city == null || city.isBlank()) {
            return null;
        }
        boolean indian = l.getDestinationPincode() != null && l.getDestinationPincode().matches("\\d{6}");
        return DestinationCity.spelled((indian ? city.substring(city.lastIndexOf(',') + 1) : city).trim());
    }

    /** The charges before GST; worked back from the total on a line raised before they were stored. */
    private static BigDecimal taxable(CustomerInvoiceLine l) {
        return l.getTaxableAmount() != null ? l.getTaxableAmount()
                : nz(l.getAmount()).subtract(nz(l.getGstAmount())).subtract(nz(l.getExpenseAmount())).max(BigDecimal.ZERO);
    }

    /** What is left of the sub total after every other charge, so a row always adds up, with or without a saved breakup. */
    private static BigDecimal freight(CustomerInvoiceLine l) {
        return taxable(l).subtract(nz(l.getFuelCharge())).subtract(nz(l.getDocketCharge())).subtract(otherCharges(l));
    }

    private static BigDecimal otherCharges(CustomerInvoiceLine l) {
        return OTHER.values().stream().map(value -> nz(value.apply(l))).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal sum(List<CustomerInvoiceLine> lines, Function<CustomerInvoiceLine, BigDecimal> value) {
        return lines.stream().map(value).map(InvoiceWorkbook::nz).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal nz(BigDecimal b) {
        return b == null ? BigDecimal.ZERO : b;
    }

    private static String percent(BigDecimal p) {
        return p.signum() == 0 ? "0" : p.stripTrailingZeros().toPlainString();
    }

    private static String or(String v) {
        return v == null ? "" : v;
    }

    private static String day(LocalDate d) {
        return d == null ? "" : DAY.format(d);
    }

    private static String shown(Object v) {
        return v instanceof LocalDate d ? day(d) : v == null ? "" : v.toString();
    }

    // ------------------------------------------------------------------ cells

    /** Adds {@code count} rows of a height; returns the first. */
    private int rows(int count, float points) {
        int first = next;
        for (int n = 0; n < count; n++) {
            s.createRow(next++).setHeightInPoints(points);
        }
        return first;
    }

    /** Makes the rows from {@code top} tall enough for a text wrapped over the columns; Excel does not do it for merged cells. */
    private void fit(int top, int count, XSSFRichTextString t, int from, int to) {
        int width = 0;
        for (int c = from; c <= to; c++) {
            width += WIDTHS[c];
        }
        int lines = 0;
        for (String part : t.getString().split("\n", -1)) {
            lines += Math.max(1, (int) Math.ceil(part.length() / (width * 1.25)));
        }
        float have = 0;
        for (int n = 0; n < count; n++) {
            have += s.getRow(top + n).getHeightInPoints();
        }
        float need = Math.min(409, lines * LINE + 3);
        if (need > have) {
            Row last = s.getRow(top + count - 1);
            last.setHeightInPoints(Math.min(409, last.getHeightInPoints() + need - have));
        }
    }

    /** A bordered box over the rows and columns. */
    private void box(int top, int bottom, int from, int to, Object value, CellStyle style) {
        for (int r = top; r <= bottom; r++) {
            for (int c = from; c <= to; c++) {
                put(r, c, null, style);
            }
        }
        put(top, from, value, style);
        if (top != bottom || from != to) {
            s.addMergedRegionUnsafe(new CellRangeAddress(top, bottom, from, to));
        }
    }

    /** Text is written as a text cell, so a name starting with "=" is never run as a formula. */
    private void put(int row, int column, Object value, CellStyle style) {
        Row r = s.getRow(row);
        Cell c = r.getCell(column) != null ? r.getCell(column) : r.createCell(column);
        CellStyle st = row == 0 ? edge(style, "top") : style;
        c.setCellStyle(column == 0 ? edge(st, "left") : column == LAST ? edge(st, "right") : st);
        if (value instanceof LocalDate d) {
            c.setCellValue(d);
        } else if (value instanceof Number n) {
            c.setCellValue(n.doubleValue());
        } else if (value instanceof XSSFRichTextString t) {
            c.setCellValue(t);
        } else if (value != null) {
            c.setCellValue(value.toString());
        }
    }

    /** Parts joined; one starting with "*" (after a line break, if any) is bold. */
    private XSSFRichTextString text(String... parts) {
        if (parts.length == 1 && !parts[0].startsWith("*")) {
            return new XSSFRichTextString(parts[0]);
        }
        XSSFRichTextString t = new XSSFRichTextString();
        for (String part : parts) {
            boolean strong = part.startsWith("*") || part.startsWith("\n*");
            String shown = strong ? part.replaceFirst("\\*", "") : part;
            if (!shown.isEmpty()) {
                t.append(shown, strong ? boldFont : plainFont);
            }
        }
        return t;
    }

    private CellStyle left() {
        return style(8, false, HorizontalAlignment.LEFT, null);
    }

    private CellStyle style(int size, boolean strong, HorizontalAlignment align, String format) {
        return styles.computeIfAbsent(size + "|" + strong + "|" + align + "|" + format, k -> {
            CellStyle st = wb.createCellStyle();
            st.setFont(font(size, strong));
            st.setAlignment(align);
            st.setVerticalAlignment(VerticalAlignment.TOP);
            st.setWrapText(format == null);
            st.setBorderTop(BorderStyle.THIN);
            st.setBorderBottom(BorderStyle.THIN);
            st.setBorderLeft(BorderStyle.THIN);
            st.setBorderRight(BorderStyle.THIN);
            if (format != null) {
                st.setDataFormat(wb.createDataFormat().getFormat(format));
            }
            return st;
        });
    }

    private XSSFFont font(int size, boolean strong) {
        XSSFFont f = wb.createFont();
        f.setFontName("Arial");
        f.setFontHeightInPoints((short) size);
        f.setBold(strong);
        return f;
    }

    /**
     * A saved logo or stamp inside the box, in its own proportions; a stamp (one tall row) sits below the two lines of text.
     * False when there is none, or Excel cannot show it (WebP).
     */
    private boolean picture(String dataUrl, int from, int to, int top, int count) {
        boolean png = dataUrl != null && dataUrl.startsWith("data:image/png;base64,");
        if (!png && (dataUrl == null || !dataUrl.startsWith("data:image/jpeg;base64,"))) {
            return false;
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(dataUrl.substring(dataUrl.indexOf(',') + 1));
        } catch (IllegalArgumentException e) {
            return false;
        }
        return place(bytes, png, from, to, top, count, count == 1 ? Units.pointsToPixel(2 * LINE + 4) : 4);
    }

    /** Puts a picture in the middle of the columns, {@code above} pixels below the first row's top, as large as fits. */
    private boolean place(byte[] bytes, boolean png, int from, int to, int top, int count, double above) {
        BufferedImage image;
        try {
            image = ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            return false;
        }
        if (image == null) {
            return false;
        }
        double width = 0;
        for (int c = from; c <= to; c++) {
            width += s.getColumnWidthInPixels(c);
        }
        double height = 0;
        for (int n = 0; n < count; n++) {
            height += Units.pointsToPixel(s.getRow(top + n).getHeightInPoints());
        }
        double scale = Math.min((width - 12) / image.getWidth(), (height - above - 4) / image.getHeight());
        double w = image.getWidth() * scale;
        double h = image.getHeight() * scale;
        int[] across = at((width - w) / 2, from, true);
        int[] down = at(above, top, false);
        // Fixed to one cell with its own size, as in the owner's file: phone and Mac previews ignore the two-cell kind.
        XSSFDrawing drawing = (XSSFDrawing) s.createDrawingPatriarch();
        XSSFPicture picture = drawing.createPicture(new XSSFClientAnchor(across[1], down[1], across[1], down[1], across[0], down[0], across[0], down[0]),
                wb.addPicture(bytes, png ? Workbook.PICTURE_TYPE_PNG : Workbook.PICTURE_TYPE_JPEG));
        long cx = Math.round(w * Units.EMU_PER_PIXEL);
        long cy = Math.round(h * Units.EMU_PER_PIXEL);
        // Excel places it by the cell; Mac and iPhone previews by its distance from the corner, with columns drawn 15% wider.
        var frame = picture.getCTPicture().getSpPr().getXfrm();
        frame.getOff().setX(Math.round(1.15 * (across[1] + pixelsBefore(across[0], true) * Units.EMU_PER_PIXEL)));
        frame.getOff().setY(down[1] + pixelsBefore(down[0], false) * Units.EMU_PER_PIXEL);
        frame.getExt().setCx(cx);
        frame.getExt().setCy(cy);
        var sheet = drawing.getCTDrawing();
        var two = sheet.getTwoCellAnchorArray(sheet.sizeOfTwoCellAnchorArray() - 1);
        var one = sheet.addNewOneCellAnchor();
        one.setFrom(two.getFrom());
        one.addNewExt().setCx(cx);
        one.getExt().setCy(cy);
        one.setPic(picture.getCTPicture());
        one.addNewClientData();
        sheet.removeTwoCellAnchor(sheet.sizeOfTwoCellAnchorArray() - 1);
        return true;
    }

    /** The column (or row) a distance in pixels falls in, counted from {@code first}, and how far into it (EMU). */
    private int[] at(double pixels, int first, boolean column) {
        int n = first;
        while (true) {
            double size = pixels(n, column);
            if (pixels <= size) {
                return new int[] {n, (int) Math.round(pixels * Units.EMU_PER_PIXEL)};
            }
            pixels -= size;
            n++;
        }
    }

    private double pixels(int n, boolean column) {
        return column ? s.getColumnWidthInPixels(n) : Units.pointsToPixel(s.getRow(n).getHeightInPoints());
    }

    private long pixelsBefore(int n, boolean column) {
        double all = 0;
        for (int k = 0; k < n; k++) {
            all += pixels(k, column);
        }
        return Math.round(all);
    }

    /** A rupee amount in words with Indian grouping, as the printed bill writes it (amount-in-words.ts). */
    static final class AmountInWords {

        private static final String[] ONES = {"", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine", "Ten", "Eleven",
                "Twelve", "Thirteen", "Fourteen", "Fifteen", "Sixteen", "Seventeen", "Eighteen", "Nineteen"};
        private static final String[] TENS = {"", "", "Twenty", "Thirty", "Forty", "Fifty", "Sixty", "Seventy", "Eighty", "Ninety"};

        private AmountInWords() {
        }

        static String of(BigDecimal amount) {
            long value = amount.abs().movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
            long rupees = value / 100;
            int paise = (int) (value % 100);
            if (value == 0) {
                return "Zero Rupees Only";
            }
            StringBuilder out = new StringBuilder(amount.signum() < 0 ? "Minus " : "");
            if (rupees > 0) {
                out.append(number(rupees)).append(" Rupees ");
            }
            if (paise > 0) {
                out.append(rupees > 0 ? "And " : "").append(number(paise)).append(" Paise ");
            }
            return out.append("Only").toString();
        }

        private static String number(long n) {
            if (n >= 10_000_000) {
                return join(number(n / 10_000_000) + " Crore", n % 10_000_000, "");
            }
            if (n >= 100_000) {
                return join(number(n / 100_000) + " Lakh", n % 100_000, "");
            }
            if (n >= 1000) {
                return join(number(n / 1000) + " Thousand", n % 1000, "");
            }
            if (n >= 100) {
                return join(ONES[(int) (n / 100)] + " Hundred", n % 100, "And ");
            }
            return n < 20 ? ONES[(int) n] : join(TENS[(int) (n / 10)], n % 10, "");
        }

        private static String join(String head, long rest, String link) {
            return rest == 0 ? head : head + " " + link + number(rest);
        }
    }
}
