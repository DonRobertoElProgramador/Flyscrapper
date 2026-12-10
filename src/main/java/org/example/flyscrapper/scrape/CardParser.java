package org.example.flyscrapper.scrape;

import org.example.flyscrapper.model.Flight;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the visible text of one result card into a {@link Flight}.
 * Works on text instead of CSS classes, because the sites rename their classes often
 * while the text (prices, "14 h 35", "1 escala", "10:35") stays the same.
 */
public final class CardParser {

    private CardParser() {
    }

    static final Pattern PRICE = Pattern.compile(
            "((?<![\\d.,])\\d+(?:[.,\\u00a0\\u202f ]\\d{3})*(?:[.,]\\d{1,2})?)\\s?€|€\\s?((?<![\\d.,])\\d+(?:[.,\\u00a0\\u202f ]\\d{3})*(?:[.,]\\d{1,2})?)");
    static final Pattern DURATION = Pattern.compile(
            "(?<![\\d:])(\\d{1,2})\\s?h(?:oras?)?\\s?(?:(\\d{1,2})\\s?(?:min|m)?)?(?![a-zA-Z\\d])",
            Pattern.CASE_INSENSITIVE);
    static final Pattern TIME = Pattern.compile("(?<![\\d:])([01]?\\d|2[0-3]):([0-5]\\d)(?![\\d:])(\\s?\\+\\s?\\d)?");
    static final Pattern STOPS = Pattern.compile(
            "\\b(directo|sin escalas|direct|non-?stop)\\b|\\b(\\d)\\s*(escalas?|paradas?|stops?|cambios?)\\b",
            Pattern.CASE_INSENSITIVE);
    static final Pattern FLIGHT_NO = Pattern.compile("\\b((?:[A-Z]{2}|[A-Z]\\d|\\d[A-Z])\\s?\\d{2,4})\\b");
    static final Pattern OPERATED_BY = Pattern.compile(
            "(?:operado por|operated by)\\s*:?\\s*([^\\n,·|]{2,40})", Pattern.CASE_INSENSITIVE);

    /** Layover lengths ("Escala de 3h 35m en Chengdu") are not flight durations. */
    static final Pattern LAYOVER = Pattern.compile(
            "(?i)(escala de|layover of|layover|transbordo de)\\s*\\d{1,2}\\s?h(\\s?\\d{1,2}\\s?(min|m))?");
    /** Amounts that are not the fare: savings, price freeze, monthly subscription. */
    static final Pattern NOT_A_FARE = Pattern.compile(
            "(?i)(ahorra|ahorras|ahorro|save|saving|congela[^\\n]{0,40}por)\\s*(hasta\\s*)?\\d[\\d.,]*\\s?€|\\d[\\d.,]*\\s?€\\s*/\\s*mes");
    /** eDreams shows the normal price and a lower "Prime" members' price: use the normal one. */
    static final Pattern NORMAL_PRICE = Pattern.compile(
            "(?i)precio sin descuento\\s*((?<![\\d.,])\\d+(?:[.,\\u00a0\\u202f ]\\d{3})*(?:[.,]\\d{1,2})?)\\s?€");
    static final Pattern SELF_TRANSFER = Pattern.compile("(?i)por cuenta propia|self[- ]transfer|autotransbordo");
    /** eDreams: "IDA\n· Iberia". */
    static final Pattern DOT_AIRLINE = Pattern.compile("(?m)^\\s*·\\s*([^\\n·|]{2,40}?)\\s*$");

    private static final Map<String, String> AIRLINES = Map.ofEntries(
            Map.entry("IB", "Iberia"), Map.entry("QR", "Qatar Airways"), Map.entry("JL", "Japan Airlines"),
            Map.entry("NH", "ANA"), Map.entry("BA", "British Airways"), Map.entry("AY", "Finnair"),
            Map.entry("TK", "Turkish Airlines"), Map.entry("EK", "Emirates"), Map.entry("LH", "Lufthansa"),
            Map.entry("AF", "Air France"), Map.entry("KL", "KLM"), Map.entry("LX", "Swiss"),
            Map.entry("CX", "Cathay Pacific"), Map.entry("EY", "Etihad"), Map.entry("KE", "Korean Air"),
            Map.entry("OZ", "Asiana"), Map.entry("CA", "Air China"), Map.entry("MU", "China Eastern"),
            Map.entry("CZ", "China Southern"), Map.entry("SQ", "Singapore Airlines"), Map.entry("UX", "Air Europa"),
            Map.entry("VY", "Vueling"), Map.entry("LO", "LOT"), Map.entry("OS", "Austrian"), Map.entry("TP", "TAP"),
            Map.entry("AZ", "ITA Airways"), Map.entry("I2", "Iberia Express"), Map.entry("SK", "SAS"));

    /** Words that appear in image alt texts but are not airline names. */
    private static final Pattern NOT_AIRLINE = Pattern.compile(
            "(?i)^(logo|icon|icono|image|imagen|flecha|arrow|.*\\.(svg|png|jpg))$");

    /**
     * @param text   card innerText
     * @param alts   alt / aria-label / title texts of images inside the card (airline logos)
     * @return the flight, or null when the card has no usable price
     */
    public static Flight parse(String site, String destination, String text, List<String> alts,
                               String link, String defaultAirline) {
        if (text == null) return null;
        String t = text.replace(' ', ' ').replace(' ', ' ');

        double price = lowestPrice(t);
        if (price <= 0) return null;

        List<Duration> durations = new ArrayList<>();
        Matcher dm = DURATION.matcher(LAYOVER.matcher(t).replaceAll(" "));
        while (dm.find()) {
            int h = Integer.parseInt(dm.group(1));
            int m = dm.group(2) == null ? 0 : Integer.parseInt(dm.group(2));
            if (h <= 72 && m < 60) durations.add(Duration.ofHours(h).plusMinutes(m));
        }

        List<String> times = new ArrayList<>();
        Matcher tm = TIME.matcher(t);
        while (tm.find()) {
            String s = String.format("%02d:%s", Integer.parseInt(tm.group(1)), tm.group(2));
            if (tm.group(3) != null) s += tm.group(3).replaceAll("\\s", "");
            times.add(s);
        }

        List<Integer> stops = new ArrayList<>();
        Matcher sm = STOPS.matcher(t);
        while (sm.find()) {
            stops.add(sm.group(1) != null ? 0 : Integer.parseInt(sm.group(2)));
        }

        Set<String> flightNos = new LinkedHashSet<>();
        Matcher fm = FLIGHT_NO.matcher(text);
        while (fm.find()) {
            String no = fm.group(1).replace(" ", "");
            if (no.matches(".*[A-Z].*") && !no.matches("\\d+[Hh]\\d*")) flightNos.add(no);
        }

        String airline = airline(t, alts, flightNos, defaultAirline);
        if (SELF_TRANSFER.matcher(t).find()) airline += " ⚠ SELF-TRANSFER (you change airport/airline yourself)";

        return new Flight(site, destination, price, airline,
                get(times, 0), get(times, 1), get(durations, 0),
                get(times, 2), get(times, 3), get(durations, 1),
                stops.isEmpty() ? -1 : stops.get(0),
                stops.size() < 2 ? -1 : stops.get(1),
                List.copyOf(flightNos), link, text);
    }

    static double lowestPrice(String text) {
        Matcher normal = NORMAL_PRICE.matcher(text);
        if (normal.find()) return parseAmount(normal.group(1));
        String t = NOT_A_FARE.matcher(text).replaceAll(" ");
        double best = -1;
        Matcher m = PRICE.matcher(t);
        while (m.find()) {
            String raw = m.group(1) != null ? m.group(1) : m.group(2);
            double v = parseAmount(raw);
            if (v >= 50 && (best < 0 || v < best)) best = v; // below 50 € is a fee/tax line, not a fare
        }
        return best;
    }

    /** Accepts "1.234,56", "1,234.56", "1 234", "650", "650,5". */
    static double parseAmount(String raw) {
        String s = raw.replaceAll("[\\s\\u00a0\\u202f]", "");
        int lastDot = s.lastIndexOf('.');
        int lastComma = s.lastIndexOf(',');
        int lastSep = Math.max(lastDot, lastComma);
        if (lastSep >= 0 && s.length() - lastSep - 1 != 3) {
            // last separator is the decimal one
            String intPart = s.substring(0, lastSep).replaceAll("[.,]", "");
            s = intPart + "." + s.substring(lastSep + 1);
        } else {
            s = s.replaceAll("[.,]", "");
        }
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static String airline(String t, List<String> alts, Set<String> flightNos, String defaultAirline) {
        Set<String> names = new LinkedHashSet<>();
        if (alts != null) {
            for (String a : alts) {
                String s = a == null ? "" : a.trim();
                if (s.length() >= 2 && s.length() <= 40 && !NOT_AIRLINE.matcher(s).matches()) {
                    names.add(AIRLINES.getOrDefault(s.toUpperCase(java.util.Locale.ROOT), s)); // "QR" -> "Qatar Airways"
                }
            }
        }
        Matcher dot = DOT_AIRLINE.matcher(t);
        while (dot.find()) names.add(dot.group(1).trim());
        Matcher om = OPERATED_BY.matcher(t);
        while (om.find()) names.add(om.group(1).trim());
        if (names.isEmpty()) {
            for (String no : flightNos) {
                String name = AIRLINES.get(no.substring(0, 2));
                if (name != null) names.add(name);
            }
        }
        if (names.isEmpty() && defaultAirline != null) names.add(defaultAirline);
        return names.isEmpty() ? "n/a" : String.join(" + ", names);
    }

    private static <T> T get(List<T> list, int i) {
        return i < list.size() ? list.get(i) : null;
    }
}
