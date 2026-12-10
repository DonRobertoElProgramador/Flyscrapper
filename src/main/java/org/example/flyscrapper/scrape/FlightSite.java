package org.example.flyscrapper.scrape;

import org.example.flyscrapper.model.Flight;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Consumer;

/** A website we search. */
public interface FlightSite {

    /** Column header in the Excel file. */
    String name();

    /** URL of the results page for a round trip origin -> destination (IATA codes). */
    String searchUrl(String origin, String destination, LocalDate depart, LocalDate ret);

    /** Airline to report when the result card does not name one (null if unknown). */
    default String defaultAirline() {
        return null;
    }

    /**
     * Called after the results page was read. Sites whose first page only shows the outbound flight
     * (Qatar) go on to the return page here and give back round-trip offers.
     */
    default List<Flight> complete(BrowserSession browser, String destination, List<Flight> read,
                                  Consumer<String> log) throws IOException, InterruptedException {
        return read;
    }
}
