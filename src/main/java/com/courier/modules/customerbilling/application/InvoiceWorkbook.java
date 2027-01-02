package com.courier.modules.customerbilling.application;

import com.courier.modules.customerbilling.application.CustomerBillingService.InvoiceView;
import com.courier.modules.customerbilling.domain.CustomerInvoice;
import com.courier.modules.customerbilling.domain.CustomerInvoiceLine;
import com.courier.modules.customerbilling.domain.CustomerInvoicePayment;
import com.courier.modules.customerbilling.domain.InvoiceStatus;
import com.courier.modules.shipment.domain.DestinationCity;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;

/**
 * One proforma or invoice as an Excel file, with the same figures as the printed bill: "Invoice" (its details, both parties, the
 * summary of freight with GST, and what is still owed), "Shipments" (a row per booking with every charge, and the totals) and
 * "Payments". Amounts, weights and dates are real numbers and dates; numbers that are names (GSTIN, account, shipment no.) are text.
 */
public final class InvoiceWorkbook {

    private final Workbook wb;
    private final CellStyle bold;
    private final CellStyle money;
    private final CellStyle boldMoney;
    private final CellStyle weight;
    private final CellStyle boldWeight;
    private final CellStyle date;

    private InvoiceWorkbook(Workbook wb) {
        this.wb = wb;
        bold = style(null, true);
        money = style("#,##0.00", false);
        boldMoney = style("#,##0.00", true);
        weight = style("0.###", false);
        boldWeight = style("0.###", true);
        date = style("dd-mm-yyyy", false);
    }

    /** A charge column of the Shipments sheet. */
    private record Column(String header, Function<CustomerInvoiceLine, BigDecimal> value) {
    }

    private static final List<Column> CHARGES = List.of(
            new Column("Freight", CustomerInvoiceLine::getFreightCharge),
            new Column("Docket", CustomerInvoiceLine::getDocketCharge),
            new Column("Mathadi", CustomerInvoiceLine::getMathadiCharge),
            new Column("Packing", CustomerInvoiceLine::getPackingCharge),
            new Column("Fuel Surcharge", CustomerInvoiceLine::getFuelCharge),
            new Column("FOV", CustomerInvoiceLine::getFovCharge),
            new Column("ODA", CustomerInvoiceLine::getOdaCharge),
            new Column("Other", CustomerInvoiceLine::getOtherCharge),
            new Column("Taxable Amount", InvoiceWorkbook::taxable),
            new Column("Additional Charges (No GST)", CustomerInvoiceLine::getExpenseAmount),
            new Column("Sub Total (Before GST)", l -> taxable(l).add(nz(l.getExpenseAmount()))));

    public static byte[] of(InvoiceView view) {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            InvoiceWorkbook w = new InvoiceWorkbook(wb);
            w.invoiceSheet(view);
            w.shipmentsSheet(view.lines());
            w.paymentsSheet(view.payments());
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

    private void invoiceSheet(InvoiceView v) {
        CustomerInvoice i = v.invoice();
        var c = v.customer();
        var co = v.issuer();
        boolean proforma = !i.isApproved();
        Sheet s = wb.createSheet("Invoice");
        s.setColumnWidth(0, 34 * 256);
        s.setColumnWidth(1, 60 * 256);

        section(s, proforma ? "PROFORMA INVOICE" : "TAX INVOICE");
        pair(s, proforma ? "Proforma No." : "Invoice No.", i.getInvoiceNumber());
        if (!proforma && i.getProformaNumber() != null && !i.getProformaNumber().equals(i.getInvoiceNumber())) {
            pair(s, "Proforma No.", i.getProformaNumber());
        }
        pair(s, "Invoice Date", i.getInvoiceDate());
        pair(s, "Service Period From", i.getPeriodFrom());
        pair(s, "Service Period To", i.getPeriodTo());
        pair(s, "Credit Period (Days)", i.getCreditDays());
        pair(s, "Due Date", i.dueDate());
        pair(s, "Payment Status", words(i.getStatus().name()));
        pair(s, "PO No.", i.getPoNumber());
        pair(s, "PO Date", i.getPoDate());
        pair(s, "Vendor Code", i.getVendorCode());
        pair(s, "IRN No.", i.getIrn());
        pair(s, "Ack No.", i.getAckNo());
        pair(s, "Ack Date", i.getAckDate());
        pair(s, "RCM Applicable", "No");
        pair(s, "Place of Supply", i.getSupplyState() != null ? i.getSupplyState() : c.billingState());
        pair(s, "State Code", i.getSupplyStateCode());
        pair(s, "Remarks", i.getRemarks());

        section(s, "CUSTOMER");
        pair(s, "Customer Name", c.name());
        pair(s, "Customer A/C No.", c.code());
        pair(s, "GSTIN", c.gstNumber());
        pair(s, "Address", c.billingAddress());
        pair(s, "Mobile", c.mobile());
        pair(s, "Email ID", c.email());

        if (co != null) {
            section(s, "COMPANY");
            pair(s, "Name", co.name());
            pair(s, "Address", co.address());
            pair(s, "GSTIN", co.gstNumber());
            pair(s, "PAN No.", co.panNumber());
            pair(s, "State", co.state());
            pair(s, "State Code", co.stateCode());
            pair(s, "MSME Reg. No.", co.msmeRegNo());
            pair(s, "SAC/HSN Code", co.sacCode());
            pair(s, "Description of Service", co.serviceDescription());
            pair(s, "Bank Name", co.bankName());
            pair(s, "Branch Name", co.bankBranch());
            pair(s, "A/C No.", co.bankAccountNo());
            pair(s, "IFSC Code", co.bankIfsc());
            pair(s, "Tel. No.", co.phone());
            pair(s, "Email ID", co.email());
            pair(s, "Website", co.website());
        }

        section(s, "SUMMARY OF FREIGHT");
        pair(s, "Shipments", i.getShipmentsCount());
        pair(s, "Packages", i.getTotalQuantity());
        put(row(s, "Weight (kg)"), 1, i.getTotalWeight(), weight);
        if (i.getTaxableAmount() != null) {
            BigDecimal pct = nz(i.getGstPercent());
            pair(s, "Taxable Amount", i.getTaxableAmount());
            pair(s, "CGST @ " + percent(pct.divide(BigDecimal.valueOf(2))) + "%", nz(i.getCgstAmount()));
            pair(s, "SGST @ " + percent(pct.divide(BigDecimal.valueOf(2))) + "%", nz(i.getSgstAmount()));
            pair(s, "IGST @ " + percent(pct) + "%", nz(i.getIgstAmount()));
            pair(s, "Total GST", nz(i.getGstAmount()));
            pair(s, "Additional Charges (No GST)", nz(i.getExpenseAmount()));
            pair(s, "Round Off", nz(i.getRoundOff()));
        } else {
            // Raised before GST was worked out on the invoice: the bookings' own GST, as the printed bill shows it.
            pair(s, "Taxable Amount", sum(v.lines(), InvoiceWorkbook::taxable));
            pair(s, "GST (As Booked)", nz(i.getGstAmount()));
            pair(s, "Additional Charges (No GST)", sum(v.lines(), CustomerInvoiceLine::getExpenseAmount));
        }
        put(row(s, "Grand Total"), 1, i.getTotalAmount(), boldMoney);
        pair(s, "Paid at Booking", nz(i.getPrepaidAmount()));
        pair(s, "Received Since", nz(i.getAmountPaid()));
        put(row(s, "Balance Due"), 1, i.getStatus() == InvoiceStatus.CANCELLED ? BigDecimal.ZERO : v.balance(), boldMoney);
    }

    private void shipmentsSheet(List<CustomerInvoiceLine> lines) {
        Sheet s = wb.createSheet("Shipments");
        String[] first = {"Sr. No.", "Date", "Shipment No.", "Consignee", "Destination", "Pincode", "Packages", "Weight (kg)", "Mode", "Payment Mode"};
        int[] widths = {8, 13, 20, 32, 22, 11, 11, 13, 16, 16};
        Row h = s.createRow(0);
        for (int c = 0; c < first.length; c++) {
            put(h, c, first[c], bold);
            s.setColumnWidth(c, widths[c] * 256);
        }
        int charge = first.length;
        int note = charge + CHARGES.size();
        for (int c = 0; c < CHARGES.size(); c++) {
            put(h, charge + c, CHARGES.get(c).header(), bold);
            s.setColumnWidth(charge + c, Math.max(13, CHARGES.get(c).header().length() + 3) * 256);
        }
        put(h, note, "Additional Charges Note", bold);
        s.setColumnWidth(note, 36 * 256);

        int n = 0;
        for (CustomerInvoiceLine l : lines) {
            Row r = s.createRow(++n);
            put(r, 0, n, null);
            put(r, 1, l.getBookingDate(), date);
            put(r, 2, l.getShipmentNumber(), null);
            put(r, 3, l.getConsignee(), null);
            put(r, 4, destination(l), null);
            put(r, 5, l.getDestinationPincode(), null);
            put(r, 6, l.getQuantity(), null);
            put(r, 7, l.getActualWeight(), weight);
            put(r, 8, l.getMode(), null);
            put(r, 9, l.getPaymentMode(), null);
            for (int c = 0; c < CHARGES.size(); c++) {
                put(r, charge + c, CHARGES.get(c).value().apply(l), money);
            }
            put(r, note, l.getExpenseNote(), null);
        }
        Row t = s.createRow(n + 1);
        put(t, 0, "Total", bold);
        put(t, 6, lines.stream().mapToInt(CustomerInvoiceLine::getQuantity).sum(), bold);
        put(t, 7, sum(lines, CustomerInvoiceLine::getActualWeight), boldWeight);
        for (int c = 0; c < CHARGES.size(); c++) {
            put(t, charge + c, sum(lines, CHARGES.get(c).value()), boldMoney);
        }
        s.createFreezePane(3, 1);
    }

    private void paymentsSheet(List<CustomerInvoicePayment> payments) {
        Sheet s = wb.createSheet("Payments");
        String[] head = {"Date", "Method", "Reference", "Remarks", "Amount"};
        int[] widths = {13, 16, 28, 36, 15};
        Row h = s.createRow(0);
        for (int c = 0; c < head.length; c++) {
            put(h, c, head[c], bold);
            s.setColumnWidth(c, widths[c] * 256);
        }
        int n = 0;
        for (CustomerInvoicePayment p : payments) {
            Row r = s.createRow(++n);
            put(r, 0, p.getPaidOn(), date);
            put(r, 1, words(p.getMethod().name()), null);
            put(r, 2, p.getReference(), null);
            put(r, 3, p.getRemarks(), null);
            put(r, 4, p.getAmount(), money);
        }
        Row t = s.createRow(n + 1);
        put(t, 0, payments.isEmpty() ? "No payment recorded yet" : "Total", bold);
        if (!payments.isEmpty()) {
            put(t, 4, payments.stream().map(CustomerInvoicePayment::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add), boldMoney);
        }
        s.createFreezePane(0, 1);
    }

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

    private static BigDecimal sum(List<CustomerInvoiceLine> lines, Function<CustomerInvoiceLine, BigDecimal> value) {
        return lines.stream().map(value).map(InvoiceWorkbook::nz).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal nz(BigDecimal b) {
        return b == null ? BigDecimal.ZERO : b;
    }

    private static String percent(BigDecimal p) {
        return p.signum() == 0 ? "0" : p.stripTrailingZeros().toPlainString();
    }

    /** PARTLY_PAID: "Partly Paid"; UPI stays. */
    private static String words(String name) {
        return name.length() <= 3 ? name : DestinationCity.spelled(name.replace('_', ' '));
    }

    private void section(Sheet s, String title) {
        int at = s.getPhysicalNumberOfRows() == 0 ? 0 : s.getLastRowNum() + 2;
        put(s.createRow(at), 0, title, bold);
    }

    private Row row(Sheet s, String label) {
        Row r = s.createRow(s.getLastRowNum() + 1);
        put(r, 0, label, null);
        return r;
    }

    private void pair(Sheet s, String label, Object value) {
        put(row(s, label), 1, value, value instanceof BigDecimal ? money : value instanceof LocalDate ? date : null);
    }

    /** Text is written as a text cell, so a name starting with "=" is never run as a formula. */
    private static void put(Row r, int column, Object value, CellStyle style) {
        if (value == null) {
            return;
        }
        Cell c = r.createCell(column);
        if (value instanceof LocalDate d) {
            c.setCellValue(d);
        } else if (value instanceof Number n) {
            c.setCellValue(n.doubleValue());
        } else {
            c.setCellValue(value.toString());
        }
        if (style != null) {
            c.setCellStyle(style);
        }
    }

    private CellStyle style(String format, boolean strong) {
        CellStyle st = wb.createCellStyle();
        if (format != null) {
            st.setDataFormat(wb.createDataFormat().getFormat(format));
        }
        if (strong) {
            Font f = wb.createFont();
            f.setBold(true);
            st.setFont(f);
        }
        return st;
    }
}
