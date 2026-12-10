package org.example.flyscrapper.model;

import java.time.Duration;
import java.util.List;

/**
 * One round-trip offer as read from a result card. {@code price} is always the round-trip total.
 * Fields that a site does not show are null (or -1 for stops).
 */
public record Flight(
        String site,
        String destination,
        double price,
        String airline,
        String outboundDeparture,
        String outboundArrival,
        Duration outboundDuration,
        String returnDeparture,
        String returnArrival,
        Duration returnDuration,
        int outboundStops,
        int returnStops,
        List<String> flightNumbers,
        String link,
        String rawText) {

    public Flight withPrice(double newPrice) {
        return new Flight(site, destination, newPrice, airline, outboundDeparture, outboundArrival, outboundDuration,
                returnDeparture, returnArrival, returnDuration, outboundStops, returnStops, flightNumbers, link, rawText);
    }

    /** Same offer with the return leg filled in (for sites that show the return on a second page). */
    public Flight withReturn(String dep, String arr, Duration dur, int stops, List<String> moreFlightNos,
                             double totalPrice, String moreRaw) {
        List<String> nos = new java.util.ArrayList<>(flightNumbers);
        moreFlightNos.stream().filter(n -> !nos.contains(n)).forEach(nos::add);
        return new Flight(site, destination, totalPrice, airline, outboundDeparture, outboundArrival, outboundDuration,
                dep, arr, dur, outboundStops, stops, List.copyOf(nos), link,
                rawText + "\n----- RETURN -----\n" + moreRaw);
    }

    /** True when only the outbound leg could be read (Qatar), so the price is not the round trip. */
    public boolean outboundOnly() {
        return rawText != null && rawText.contains("price is OUTBOUND ONLY");
    }

    /** Separate tickets joined by the site: you change airport/airline and recheck bags yourself. */
    public boolean selfTransfer() {
        return airline != null && airline.contains("SELF-TRANSFER");
    }

    /** No stops on the way out nor on the way back. */
    public boolean direct() {
        return outboundStops == 0 && returnStops == 0;
    }

    /** Outbound + return duration; legs the site did not show count as zero. */
    public Duration totalDuration() {
        Duration d = Duration.ZERO;
        if (outboundDuration != null) d = d.plus(outboundDuration);
        if (returnDuration != null) d = d.plus(returnDuration);
        return d;
    }

    public static String fmt(Duration d) {
        if (d == null) return "n/a";
        return d.toHours() + "h " + String.format("%02d", d.toMinutesPart()) + "m";
    }

    public static String stopsText(int stops) {
        if (stops < 0) return "stops n/a";
        if (stops == 0) return "direct";
        return stops + (stops == 1 ? " stop" : " stops");
    }
}
