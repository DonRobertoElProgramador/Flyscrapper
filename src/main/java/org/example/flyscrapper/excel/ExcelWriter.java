package org.example.flyscrapper.excel;

import org.apache.poi.common.usermodel.HyperlinkType;
import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.HorizontalAlignment;
import org.apache.poi.ss.usermodel.Hyperlink;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFColor;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.example.flyscrapper.model.DateRange;
import org.example.flyscrapper.model.Flight;
import org.example.flyscrapper.model.SiteResult;

import java.io.IOException;
import java.io.OutputStream;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * Sheet "Flights":
 * <pre>
 *  Dates                         | Skyscanner          | Qatar Airways       | ...
 *                                | Cheaper | Faster    | Cheaper | Faster    |
 *  FROM 01-03-2027 TO 15-03-2027 | ...     | ...       | ...
 * </pre>
 * Both cells of a site are soft green when its cheapest offer is also the one with the fewest total hours.
 * The raw workbook ({@link #buildRaw}) lists every offer that was read, one per row, with the page text it came from.
 */
public final class ExcelWriter {

    private ExcelWriter() {
    }

    /** The file with what interests us: cheapest and fastest offer per date range and site. */
    public static XSSFWorkbook build(Map<DateRange, Map<String, SiteResult>> results, List<String> siteNames) {
        XSSFWorkbook wb = new XSSFWorkbook();
        buildSummary(wb, new Styles(wb), results, siteNames);
        return wb;
    }

    /** The file with every offer that was read. */
    public static XSSFWorkbook buildRaw(Map<DateRange, Map<String, SiteResult>> results) {
        XSSFWorkbook wb = new XSSFWorkbook();
        buildAllOffers(wb, new Styles(wb), results);
        return wb;
    }

    public static void write(XSSFWorkbook wb, OutputStream out) throws IOException {
        wb.write(out);
    }

    private static void buildSummary(XSSFWorkbook wb, Styles st, Map<DateRange, Map<String, SiteResult>> results,
                                     List<String> siteNames) {
        Sheet sh = wb.createSheet("Flights");
        int lastCol = siteNames.size() * 2;
        int top = writeBestLines(wb, sh, st, results, lastCol);   // rows 0..3, then a blank row
        Row h1 = sh.createRow(top);
        Row h2 = sh.createRow(top + 1);
        h1.setHeightInPoints(22);
        cell(h1, 0, "Dates", st.header);
        cell(h2, 0, null, st.header);
        sh.addMergedRegion(new CellRangeAddress(top, top + 1, 0, 0));
        sh.setColumnWidth(0, 50 * 256);

        for (int i = 0; i < siteNames.size(); i++) {
            int c = 1 + i * 2;
            cell(h1, c, siteNames.get(i), st.header);
            cell(h1, c + 1, null, st.header);
            sh.addMergedRegion(new CellRangeAddress(top, top, c, c + 1));
            cell(h2, c, "Cheaper", st.subHeader);
            cell(h2, c + 1, "Faster (less time)", st.subHeader);
            sh.setColumnWidth(c, 48 * 256);
            sh.setColumnWidth(c + 1, 48 * 256);
        }
        sh.createFreezePane(1, top + 2);

        int r = top + 2;
        for (Map.Entry<DateRange, Map<String, SiteResult>> e : results.entrySet()) {
            Row row = sh.createRow(r++);
            cell(row, 0, e.getKey().label(), st.date);
            int maxLines = 1;
            for (int i = 0; i < siteNames.size(); i++) {
                int c = 1 + i * 2;
                SiteResult sr = e.getValue().get(siteNames.get(i));
                if (sr == null || sr.flights().isEmpty()) {
                    String msg = sr == null ? "not searched" : "No results" + (sr.error() == null || sr.error().isBlank() ? "" : "\n" + sr.error());
                    cell(row, c, msg, st.empty);
                    cell(row, c + 1, msg, st.empty);
                    maxLines = Math.max(maxLines, (int) msg.lines().count());
                    continue;
                }
                boolean green = sr.cheapestIsFastest();
                maxLines = Math.max(maxLines, flightCell(wb, row, c, sr.cheapest(), green ? st.green : st.normal));
                maxLines = Math.max(maxLines, flightCell(wb, row, c + 1, sr.fastest(), green ? st.green : st.normal));
            }
            row.setHeightInPoints(Math.min(409, maxLines * 15f + 4));
        }
    }

    /**
     * The link is written as the last line of text, not as a cell hyperlink: LibreOffice shows a
     * hyperlinked cell as a single line, which hid the line breaks. The raw file has clickable links.
     */
    /** One offer together with the dates it belongs to. */
    record Candidate(DateRange range, Flight flight) {
        boolean touchesWeekend() {
            return isWeekend(range.from()) || isWeekend(range.to());
        }
    }

    /** Friday, Saturday and Sunday count as weekend. */
    static boolean isWeekend(java.time.LocalDate d) {
        java.time.DayOfWeek w = d.getDayOfWeek();
        return w == java.time.DayOfWeek.FRIDAY || w == java.time.DayOfWeek.SATURDAY || w == java.time.DayOfWeek.SUNDAY;
    }

    /** Only real round trips count: a return flight is known and the price is outbound + return. */
    static boolean isRoundTrip(Flight f) {
        return !f.outboundOnly() && (f.returnDeparture() != null || f.returnDuration() != null);
    }

    static final Comparator<Candidate> CHEAPEST = Comparator.<Candidate>comparingDouble(c -> c.flight().price())
            .thenComparing(c -> c.flight().totalDuration());
    static final Comparator<Candidate> FASTEST = Comparator.<Candidate, java.time.Duration>comparing(
            c -> c.flight().totalDuration()).thenComparingDouble(c -> c.flight().price());

    static List<Candidate> candidates(Map<DateRange, Map<String, SiteResult>> results) {
        List<Candidate> out = new java.util.ArrayList<>();
        results.forEach((range, perSite) -> perSite.values().forEach(sr -> sr.flights().stream()
                .filter(ExcelWriter::isRoundTrip)
                .filter(f -> f.totalDuration().compareTo(java.time.Duration.ZERO) > 0)
                .forEach(f -> out.add(new Candidate(range, f)))));
        return out;
    }

    /** Writes the four "best of" lines at the top of the sheet; returns the first row after them. */
    private static int writeBestLines(XSSFWorkbook wb, Sheet sh, Styles st,
                                      Map<DateRange, Map<String, SiteResult>> results, int lastCol) {
        List<Candidate> all = candidates(results);
        List<Candidate> noSelf = all.stream().filter(c -> !c.flight().selfTransfer()).toList();
        List<Candidate> weekdays = all.stream().filter(c -> !c.touchesWeekend()).toList();
        List<Candidate> weekdaysNoSelf = weekdays.stream().filter(c -> !c.flight().selfTransfer()).toList();
        List<Candidate> direct = all.stream().filter(c -> c.flight().direct()).toList();
        String any = " (self-transfer allowed)";
        String none = " (no self-transfer)";
        String wk = ", Mon-Thu dates";
        Object[][] lines = {
                {"Cheapest" + any, all.stream().min(CHEAPEST)},
                {"Cheapest" + none, noSelf.stream().min(CHEAPEST)},
                {"Fastest" + any, all.stream().min(FASTEST)},
                {"Fastest" + none, noSelf.stream().min(FASTEST)},
                {"Cheapest" + wk + any, weekdays.stream().min(CHEAPEST)},
                {"Cheapest" + wk + none, weekdaysNoSelf.stream().min(CHEAPEST)},
                {"Fastest" + wk + any, weekdays.stream().min(FASTEST)},
                {"Fastest" + wk + none, weekdaysNoSelf.stream().min(FASTEST)},
                {"Cheapest direct flight (no stops)", direct.stream().min(CHEAPEST)},
        };
        int r = 0;
        for (Object[] line : lines) {
            @SuppressWarnings("unchecked")
            java.util.Optional<Candidate> best = (java.util.Optional<Candidate>) line[1];
            Row row = sh.createRow(r);
            row.setHeightInPoints(20);
            Cell label = cell(row, 0, line[0] + ":", st.bestLabel);
            String text = best.map(ExcelWriter::oneLine).orElse("none found");
            Cell c = cell(row, 1, text, st.bestText);
            for (int i = 2; i <= Math.max(1, lastCol); i++) cell(row, i, null, st.bestText);
            if (lastCol > 1) sh.addMergedRegion(new CellRangeAddress(r, r, 1, lastCol));
            best.map(b -> b.flight().link()).filter(l -> l.startsWith("http")).ifPresent(l -> {
                Hyperlink link = wb.getCreationHelper().createHyperlink(HyperlinkType.URL);
                link.setAddress(l);
                c.setHyperlink(link);
            });
            r++;
        }
        return r + 1; // one blank row before the headers
    }

    private static final java.time.format.DateTimeFormatter DAY =
            java.time.format.DateTimeFormatter.ofPattern("EEE dd-MM-yyyy", java.util.Locale.ENGLISH);

    static String oneLine(Candidate c) {
        Flight f = c.flight();
        return String.format("%,.2f €", f.price()) + "  ·  " + c.range().from().format(DAY) + " → "
                + c.range().to().format(DAY) + "  ·  " + f.site() + "  ·  " + f.airline()
                + "  ·  MAD→" + f.destination() + " " + times(f.outboundDeparture(), f.outboundArrival())
                + " (" + Flight.fmt(f.outboundDuration()) + ", " + Flight.stopsText(f.outboundStops()) + ")"
                + "  ·  " + f.destination() + "→MAD " + times(f.returnDeparture(), f.returnArrival())
                + " (" + Flight.fmt(f.returnDuration()) + ", " + Flight.stopsText(f.returnStops()) + ")"
                + "  ·  total " + Flight.fmt(f.totalDuration());
    }

    private static int flightCell(XSSFWorkbook wb, Row row, int col, Flight f, CellStyle style) {
        String text = describe(f);
        cell(row, col, text, style);
        return (int) text.lines().count();
    }

    static String describe(Flight f) {
        String route = "MAD→" + f.destination();
        String back = f.destination() + "→MAD";
        StringBuilder sb = new StringBuilder();
        sb.append(f.outboundOnly() ? "Price (OUTBOUND ONLY): " : "Price (round trip): ")
                .append(String.format("%,.2f €", f.price())).append('\n');
        sb.append("Airline: ").append(f.airline()).append('\n');
        sb.append("Outbound ").append(route).append(": ").append(times(f.outboundDeparture(), f.outboundArrival())).append('\n');
        sb.append("Outbound duration: ").append(Flight.fmt(f.outboundDuration())).append('\n');
        sb.append("Outbound stops: ").append(Flight.stopsText(f.outboundStops())).append('\n');
        sb.append("Return ").append(back).append(": ").append(times(f.returnDeparture(), f.returnArrival())).append('\n');
        sb.append("Return duration: ").append(Flight.fmt(f.returnDuration())).append('\n');
        sb.append("Return stops: ").append(Flight.stopsText(f.returnStops())).append('\n');
        sb.append("Total travel time: ").append(Flight.fmt(f.totalDuration())).append('\n');
        sb.append("Flight no.: ").append(f.flightNumbers().isEmpty() ? "n/a" : String.join(", ", f.flightNumbers()));
        if (f.link() != null) sb.append('\n').append("Link: ").append(f.link());
        return sb.toString();
    }

    private static String times(String dep, String arr) {
        if (dep == null && arr == null) return "times n/a";
        return (dep == null ? "?" : dep) + " → " + (arr == null ? "?" : arr);
    }

    private static void buildAllOffers(XSSFWorkbook wb, Styles st, Map<DateRange, Map<String, SiteResult>> results) {
        Sheet sh = wb.createSheet("All offers");
        String[] head = {"Dates", "Site", "Destination", "Price (€)", "Airline", "Dep. leave", "Dep. arrive",
                "Dep. hours", "Dep. stops", "Ret. leave", "Ret. arrive", "Ret. hours", "Ret. stops",
                "Total hours", "Flight no.", "Link", "Page text (raw)"};
        Row h = sh.createRow(0);
        for (int i = 0; i < head.length; i++) cell(h, i, head[i], st.subHeader);
        int r = 1;
        for (Map<String, SiteResult> perSite : results.values()) {
            for (SiteResult sr : perSite.values()) {
                for (Flight f : sr.flights()) {
                    Row row = sh.createRow(r++);
                    int c = 0;
                    row.createCell(c++).setCellValue(sr.range().label());
                    row.createCell(c++).setCellValue(f.site());
                    row.createCell(c++).setCellValue(f.destination());
                    row.createCell(c++).setCellValue(f.price());
                    row.createCell(c++).setCellValue(f.airline());
                    row.createCell(c++).setCellValue(nz(f.outboundDeparture()));
                    row.createCell(c++).setCellValue(nz(f.outboundArrival()));
                    row.createCell(c++).setCellValue(Flight.fmt(f.outboundDuration()));
                    row.createCell(c++).setCellValue(f.outboundStops() < 0 ? "" : String.valueOf(f.outboundStops()));
                    row.createCell(c++).setCellValue(nz(f.returnDeparture()));
                    row.createCell(c++).setCellValue(nz(f.returnArrival()));
                    row.createCell(c++).setCellValue(Flight.fmt(f.returnDuration()));
                    row.createCell(c++).setCellValue(f.returnStops() < 0 ? "" : String.valueOf(f.returnStops()));
                    row.createCell(c++).setCellValue(Flight.fmt(f.totalDuration()));
                    row.createCell(c++).setCellValue(String.join(", ", f.flightNumbers()));
                    Cell lc = row.createCell(c++);
                    lc.setCellValue(nz(f.link()));
                    if (f.link() != null && f.link().startsWith("http")) {
                        Hyperlink link = wb.getCreationHelper().createHyperlink(HyperlinkType.URL);
                        link.setAddress(f.link());
                        lc.setHyperlink(link);
                    }
                    String raw = nz(f.rawText()).replaceAll("\\s*\\n\\s*", " | ");
                    row.createCell(c).setCellValue(raw.length() > 32000 ? raw.substring(0, 32000) : raw);
                }
            }
        }
        for (int i = 0; i < head.length - 2; i++) sh.autoSizeColumn(i);
        sh.setColumnWidth(head.length - 2, 60 * 256);
        sh.setColumnWidth(head.length - 1, 120 * 256);
        sh.createFreezePane(0, 1);
        if (r > 1) sh.setAutoFilter(new CellRangeAddress(0, r - 1, 0, head.length - 1));
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static Cell cell(Row row, int col, String value, CellStyle style) {
        Cell c = row.createCell(col);
        if (value != null) c.setCellValue(value);
        c.setCellStyle(style);
        return c;
    }

    private static final class Styles {
        final CellStyle header, subHeader, date, normal, green, empty, bestLabel, bestText;

        Styles(XSSFWorkbook wb) {
            Font bold = wb.createFont();
            bold.setBold(true);
            Font white = wb.createFont();
            white.setBold(true);
            white.setColor(org.apache.poi.ss.usermodel.IndexedColors.WHITE.getIndex());
            Font grey = wb.createFont();
            grey.setItalic(true);
            grey.setColor(org.apache.poi.ss.usermodel.IndexedColors.GREY_50_PERCENT.getIndex());

            header = base(wb, rgb(0x1F, 0x3A, 0x5F), white, HorizontalAlignment.CENTER);
            subHeader = base(wb, rgb(0xD9, 0xE1, 0xF2), bold, HorizontalAlignment.CENTER);
            date = base(wb, null, bold, HorizontalAlignment.LEFT);
            normal = base(wb, null, null, HorizontalAlignment.LEFT);
            green = base(wb, rgb(0xC6, 0xEF, 0xCE), null, HorizontalAlignment.LEFT);   // soft green
            empty = base(wb, rgb(0xF2, 0xF2, 0xF2), grey, HorizontalAlignment.LEFT);
            bestLabel = base(wb, rgb(0xFF, 0xF2, 0xCC), bold, HorizontalAlignment.LEFT);   // soft yellow
            bestText = base(wb, rgb(0xFF, 0xF2, 0xCC), null, HorizontalAlignment.LEFT);
            bestText.setWrapText(false);
        }

        private static XSSFColor rgb(int r, int g, int b) {
            return new XSSFColor(new byte[]{(byte) r, (byte) g, (byte) b}, null);
        }

        private static CellStyle base(XSSFWorkbook wb, XSSFColor fill, Font font, HorizontalAlignment align) {
            XSSFCellStyle s = wb.createCellStyle();
            s.setWrapText(true);
            s.setVerticalAlignment(VerticalAlignment.TOP);
            s.setAlignment(align);
            s.setBorderTop(BorderStyle.THIN);
            s.setBorderBottom(BorderStyle.THIN);
            s.setBorderLeft(BorderStyle.THIN);
            s.setBorderRight(BorderStyle.THIN);
            if (fill != null) {
                s.setFillForegroundColor(fill);
                s.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            }
            if (font != null) s.setFont(font);
            return s;
        }
    }
}
