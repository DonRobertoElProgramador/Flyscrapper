package org.example.flyscrapper.scrape;

import com.google.gson.JsonElement;
import org.example.flyscrapper.model.Flight;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Qatar shows the outbound flights first, each with the price of that leg. Choosing an outbound fare
 * opens the return flights, each with the price of the return leg. Round trip = outbound + return.
 */
public class QatarSite implements FlightSite {

    /** Clicks the cheapest economy fare box; returns its price, or -1. */
    private static final String CLICK_CHEAPEST_ECONOMY = """
            const num = t => { const m = t.match(/(\\d{1,3}(?:\\.\\d{3})*|\\d+)(?:,\\d+)?\\s?€/);
                               return m ? parseFloat(m[1].replace(/\\./g, '')) : Infinity; };
            const boxes = [...document.querySelectorAll('a.cabin-card')]
                .filter(a => a.offsetParent && /turista|economy/i.test(a.innerText));
            if (!boxes.length) return -1;
            boxes.sort((a, b) => num(a.innerText) - num(b.innerText));
            boxes[0].click();
            return num(boxes[0].innerText);
            """;

    /** Clicks the first (cheapest, "Classic") "Seleccionar tarifa" button that is visible. */
    private static final String SELECT_FIRST_FARE = """
            const b = [...document.querySelectorAll('button.at-select-fare-btn')].find(x => x.offsetParent);
            if (!b) return false;
            b.click();
            return true;
            """;

    @Override
    public String name() {
        return "Qatar Airways";
    }

    @Override
    public String searchUrl(String origin, String destination, LocalDate depart, LocalDate ret) {
        return "https://www.qatarairways.com/app/booking/flight-selection?widget=QR&searchType=F"
                + "&addTaxToFare=Y&minPurTime=0&selLang=es&tripType=R"
                + "&fromStation=" + origin + "&toStation=" + destination
                + "&departing=" + depart + "&returning=" + ret
                + "&bookingClass=E&adults=1&children=0&infants=0&ofw=0&teenager=0&flexibleDate=off";
    }

    @Override
    public String defaultAirline() {
        return "Qatar Airways";
    }

    @Override
    public List<Flight> complete(BrowserSession browser, String destination, List<Flight> outbound,
                                 Consumer<String> log) throws IOException, InterruptedException {
        if (outbound.isEmpty()) return outbound;
        JsonElement clicked = browser.run(CLICK_CHEAPEST_ECONOMY);
        if (clicked == null || clicked.getAsDouble() < 0) {
            log.accept("   could not open the return flights; prices are outbound only");
            return markOutboundOnly(outbound);
        }
        Thread.sleep(3000);
        JsonElement selected = browser.run(SELECT_FIRST_FARE);
        if (selected == null || !selected.getAsBoolean()) {
            log.accept("   could not choose an outbound fare; prices are outbound only");
            return markOutboundOnly(outbound);
        }

        // wait for the return page and for its list to stop growing
        List<Flight> returns = List.of();
        int last = -1;
        int stable = 0;
        long deadline = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(2500);
            JsonElement href = browser.run("return location.href");
            if (href == null || !href.getAsString().contains("boundType=I")) continue;
            List<Flight> now = new ArrayList<>();
            for (BrowserSession.RawCard c : browser.readNow()) {
                Flight f = CardParser.parse(name(), destination, c.text(), c.alts(), null, defaultAirline());
                if (f != null) now.add(f);
            }
            returns = now;
            if (!now.isEmpty() && now.size() == last && ++stable >= 2) break;
            if (now.size() != last) stable = 0;
            last = now.size();
        }
        if (returns.isEmpty()) {
            log.accept("   return flights did not show up; prices are outbound only");
            return markOutboundOnly(outbound);
        }
        log.accept("   " + returns.size() + " return flights read; combining into round trips");

        // Every outbound with the cheapest return, the cheapest outbound with every return,
        // and the fastest outbound with the fastest return.
        Comparator<Flight> byPrice = Comparator.comparingDouble(Flight::price);
        Comparator<Flight> byTime = Comparator.comparing(Flight::totalDuration);
        Flight cheapOut = outbound.stream().min(byPrice).orElseThrow();
        Flight cheapRet = returns.stream().min(byPrice).orElseThrow();
        Flight fastOut = outbound.stream().min(byTime.thenComparing(byPrice)).orElseThrow();
        Flight fastRet = returns.stream().min(byTime.thenComparing(byPrice)).orElseThrow();
        Set<Flight> result = new LinkedHashSet<>();
        for (Flight o : outbound) result.add(combine(o, cheapRet));
        for (Flight r : returns) result.add(combine(cheapOut, r));
        result.add(combine(fastOut, fastRet));
        return new ArrayList<>(result);
    }

    private static Flight combine(Flight out, Flight ret) {
        return out.withReturn(ret.outboundDeparture(), ret.outboundArrival(), ret.outboundDuration(),
                ret.outboundStops(), ret.flightNumbers(), out.price() + ret.price(),
                ret.rawText() + "\n(round trip = outbound " + out.price() + " € + return " + ret.price() + " €)");
    }

    private static List<Flight> markOutboundOnly(List<Flight> outbound) {
        return outbound.stream().map(f -> f.withReturn(null, null, null, -1, List.of(), f.price(),
                "(return not read: price is OUTBOUND ONLY)")).toList();
    }
}
