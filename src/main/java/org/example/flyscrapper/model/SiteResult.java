package org.example.flyscrapper.model;

import java.util.Comparator;
import java.util.List;

/** Everything one site returned for one date range (all destination airports together). */
public record SiteResult(String site, DateRange range, List<Flight> flights, String error) {

    private static final Comparator<Flight> BY_PRICE =
            Comparator.comparingDouble(Flight::price).thenComparing(Flight::totalDuration);
    private static final Comparator<Flight> BY_DURATION =
            Comparator.comparing(Flight::totalDuration).thenComparingDouble(Flight::price);

    public Flight cheapest() {
        return flights.stream().min(BY_PRICE).orElse(null);
    }

    /** The offer with the least total travel time (cheapest one among equally fast offers). */
    public Flight fastest() {
        return flights.stream().min(BY_DURATION).orElse(null);
    }

    /** True when the cheapest offer is also the one with the fewest total hours. */
    public boolean cheapestIsFastest() {
        Flight cheap = cheapest();
        Flight fast = flights.stream().min(BY_DURATION).orElse(null);
        return cheap != null && fast != null
                && cheap.totalDuration().compareTo(fast.totalDuration()) <= 0;
    }
}
