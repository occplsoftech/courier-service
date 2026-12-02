package com.courier.modules.partnerapi.application;

import com.courier.modules.shipment.domain.Shipment;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A 4 x 6 inch shipping label as a PDF, with the AWB as a Code 128 barcode, written by hand (two built-in fonts, rectangles
 * for the bars): no PDF library to add to the build.
 */
public final class PartnerLabelPdf {

    private static final float W = 288, H = 432;   // 4 x 6 inch in points
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);

    private PartnerLabelPdf() {
    }

    public static byte[] render(Shipment s, String customerName, String serviceName, String orderNumber) {
        StringBuilder c = new StringBuilder();
        float y = H - 30;
        text(c, "F2", 15, 14, y, "OCCPL");
        text(c, "F1", 8, 200, y + 2, s.getBookingDate() == null ? "" : DATE.format(s.getBookingDate()));
        y -= 10;
        line(c, 10, y, W - 10, y);

        // AWB barcode
        y -= 62;
        barcode(c, s.getShipmentNumber(), 14, y, W - 28, 54);
        y -= 16;
        text(c, "F2", 14, 14, y, "AWB  " + s.getShipmentNumber());
        if (orderNumber != null) {
            y -= 13;
            text(c, "F1", 9, 14, y, "Order: " + orderNumber);
        }
        y -= 9;
        line(c, 10, y, W - 10, y);

        // To
        y -= 16;
        text(c, "F2", 9, 14, y, "TO");
        y -= 14;
        text(c, "F2", 12, 14, y, clip(s.getReceiverName(), 40));
        for (String l : wrap(s.getReceiverAddress(), 46, 4)) {
            y -= 12;
            text(c, "F1", 9.5f, 14, y, l);
        }
        y -= 16;
        text(c, "F2", 16, 14, y, s.getDeliveryPincode() + (s.getToCity() == null ? "" : "  " + clip(s.getToCity(), 22)));
        y -= 13;
        text(c, "F1", 9.5f, 14, y, "Phone: " + nz(s.getReceiverContact()));
        y -= 9;
        line(c, 10, y, W - 10, y);

        // From
        y -= 14;
        text(c, "F2", 9, 14, y, "FROM");
        y -= 12;
        text(c, "F1", 9.5f, 14, y, clip(customerName != null ? customerName : s.getSenderName(), 48));
        y -= 11;
        text(c, "F1", 8.5f, 14, y, clip(s.getSenderAddress(), 56));
        y -= 11;
        text(c, "F1", 8.5f, 14, y, "Pincode " + nz(s.getPickupPincode()) + "   Phone " + nz(s.getSenderContact()));
        y -= 9;
        line(c, 10, y, W - 10, y);

        // Parcel
        y -= 15;
        String weight = s.getActualWeight() == null ? "" : s.getActualWeight().stripTrailingZeros().toPlainString() + " kg";
        text(c, "F2", 10, 14, y, "Pcs " + (s.getNumberOfPackages() == null ? 1 : s.getNumberOfPackages()) + "    Wt " + weight
                + "    " + clip(nz(serviceName), 20));
        y -= 13;
        text(c, "F1", 8.5f, 14, y, "Payment: CREDIT (billed to account)");
        text(c, "F1", 7, 14, 14, "Booked " + (s.getCreatedAt() == null ? "" : DateTimeFormatter.ofPattern("dd MMM yyyy HH:mm", Locale.ENGLISH)
                .withZone(ZoneId.of("Asia/Kolkata")).format(s.getCreatedAt())));
        return pdf(c.toString());
    }

    // ------------------------------------------------------------------ drawing

    private static void text(StringBuilder c, String font, float size, float x, float y, String s) {
        c.append("BT /").append(font).append(' ').append(n(size)).append(" Tf ").append(n(x)).append(' ').append(n(y))
                .append(" Td (").append(escape(s)).append(") Tj ET\n");
    }

    private static void line(StringBuilder c, float x1, float y1, float x2, float y2) {
        c.append("0.6 w ").append(n(x1)).append(' ').append(n(y1)).append(" m ").append(n(x2)).append(' ').append(n(y2)).append(" l S\n");
    }

    private static void barcode(StringBuilder c, String value, float x, float y, float maxWidth, float height) {
        List<Integer> widths = Code128.widths(value);
        int modules = widths.stream().mapToInt(Integer::intValue).sum();
        float m = Math.min(1.6f, maxWidth / modules);
        float px = x + (maxWidth - modules * m) / 2;
        boolean bar = true;
        for (int w : widths) {
            if (bar) c.append(n(px)).append(' ').append(n(y)).append(' ').append(n(w * m)).append(' ').append(n(height)).append(" re f\n");
            px += w * m;
            bar = !bar;
        }
    }

    private static List<String> wrap(String text, int width, int maxLines) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        StringBuilder line = new StringBuilder();
        for (String word : text.trim().split("\\s+")) {
            if (line.length() + word.length() + 1 > width && line.length() > 0) {
                out.add(line.toString());
                line.setLength(0);
                if (out.size() == maxLines) return out;
            }
            if (line.length() > 0) line.append(' ');
            line.append(word.length() > width ? word.substring(0, width) : word);
        }
        if (line.length() > 0 && out.size() < maxLines) out.add(line.toString());
        return out;
    }

    private static String clip(String s, int max) {
        if (s == null) return "";
        return s.length() <= max ? s : s.substring(0, max - 1) + ".";
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** PDF string: Latin-1 only (the built-in fonts), with ( ) \ escaped. */
    private static String escape(String s) {
        StringBuilder b = new StringBuilder();
        for (char ch : (s == null ? "" : s).toCharArray()) {
            if (ch == '(' || ch == ')' || ch == '\\') b.append('\\').append(ch);
            else if (ch >= 32 && ch < 256) b.append(ch);
            else b.append('?');
        }
        return b.toString();
    }

    private static String n(float v) {
        return String.format(Locale.ROOT, "%.2f", v);
    }

    private static byte[] pdf(String content) {
        List<String> objects = List.of(
                "<< /Type /Catalog /Pages 2 0 R >>",
                "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 " + n(W) + " " + n(H) + "] "
                        + "/Resources << /Font << /F1 4 0 R /F2 5 0 R >> >> /Contents 6 0 R >>",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>",
                "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica-Bold /Encoding /WinAnsiEncoding >>",
                "<< /Length " + content.getBytes(StandardCharsets.ISO_8859_1).length + " >>\nstream\n" + content + "endstream");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        write(out, "%PDF-1.4\n%âãÏÓ\n");
        List<Integer> offsets = new ArrayList<>();
        for (int i = 0; i < objects.size(); i++) {
            offsets.add(out.size());
            write(out, (i + 1) + " 0 obj\n" + objects.get(i) + "\nendobj\n");
        }
        int xref = out.size();
        StringBuilder x = new StringBuilder("xref\n0 " + (objects.size() + 1) + "\n0000000000 65535 f \n");
        for (int off : offsets) x.append(String.format(Locale.ROOT, "%010d 00000 n \n", off));
        x.append("trailer\n<< /Size ").append(objects.size() + 1).append(" /Root 1 0 R >>\nstartxref\n").append(xref).append("\n%%EOF\n");
        write(out, x.toString());
        return out.toByteArray();
    }

    private static void write(ByteArrayOutputStream out, String s) {
        byte[] b = s.getBytes(StandardCharsets.ISO_8859_1);
        out.write(b, 0, b.length);
    }

    /** Code 128, set B (printable ASCII), with its checksum: bar / space widths in modules, bar first. */
    static final class Code128 {
        private static final String[] PATTERNS = {
                "212222", "222122", "222221", "121223", "121322", "131222", "122213", "122312", "132212", "221213",
                "221312", "231212", "112232", "122132", "122231", "113222", "123122", "123221", "223211", "221132",
                "221231", "213212", "223112", "312131", "311222", "321122", "321221", "312212", "322112", "322211",
                "212123", "212321", "232121", "111323", "131123", "131321", "112313", "132113", "132311", "211313",
                "231113", "231311", "112133", "112331", "132131", "113123", "113321", "133121", "313121", "211331",
                "231131", "213113", "213311", "213131", "311123", "311321", "331121", "312113", "312311", "332111",
                "314111", "221411", "431111", "111224", "111422", "121124", "121421", "141122", "141221", "112214",
                "112412", "122114", "122411", "142112", "142211", "241211", "221114", "413111", "241112", "134111",
                "111242", "121142", "121241", "114212", "124112", "124211", "411212", "421112", "421211", "212141",
                "214121", "412121", "111143", "111341", "131141", "114113", "114311", "411113", "411311", "113141",
                "114131", "311141", "411131", "211412", "211214", "211232", "2331112"};
        private static final int START_B = 104, STOP = 106;

        static List<Integer> values(String text) {
            List<Integer> v = new ArrayList<>();
            v.add(START_B);
            int sum = START_B;
            int i = 1;
            for (char ch : text.toCharArray()) {
                int code = (ch < 32 || ch > 126) ? '?' - 32 : ch - 32;
                v.add(code);
                sum += code * i++;
            }
            v.add(sum % 103);
            v.add(STOP);
            return v;
        }

        static List<Integer> widths(String text) {
            List<Integer> w = new ArrayList<>();
            for (int value : values(text)) for (char d : PATTERNS[value].toCharArray()) w.add(d - '0');
            w.add(0, 10);      // quiet zone (space) — drawn as a gap: start with a space of 10 modules
            w.add(0, 0);       // a zero-width bar first, so the list still begins with a bar
            w.add(10);         // trailing quiet zone (after the stop's last bar)
            return w;
        }
    }
}
