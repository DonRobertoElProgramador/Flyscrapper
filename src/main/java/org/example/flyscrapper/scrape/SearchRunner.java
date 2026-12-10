package org.example.flyscrapper.scrape;

import org.example.flyscrapper.model.DateRange;
import org.example.flyscrapper.model.Flight;
import org.example.flyscrapper.model.SiteResult;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Runs every (date range × site × destination airport) search and collects the offers. */
public class SearchRunner {

    public static final String ORIGIN = "MAD"; // Adolfo Suárez Madrid-Barajas

    public interface Progress {
        void step(int done, int total);
    }

    private final List<FlightSite> sites;
    private final List<String> destinations;
    private final Consumer<String> log;
    private final Progress progress;
    private final BooleanSupplier cancelled;
    private final UserGate gate;
    private final Set<String> askEveryTime;
    /** Sites where you confirmed a page and no human check has shown up since: read automatically. */
    private final Set<String> trusted = new java.util.HashSet<>();

    /**
     * @param askEveryTime names of the sites where you confirm the results by pressing "Read page" until one
     *                     page went through without a human check; after that they are read automatically
     */
    public SearchRunner(List<FlightSite> sites, List<String> destinations,
                        Consumer<String> log, Progress progress, BooleanSupplier cancelled,
                        UserGate gate, Set<String> askEveryTime) {
        this.gate = gate;
        this.askEveryTime = askEveryTime;
        this.sites = sites;
        this.destinations = destinations;
        this.log = log;
        this.progress = progress;
        this.cancelled = cancelled;
    }

    /** @return for each date range (in order), the result of each site (in order) */
    public Map<DateRange, Map<String, SiteResult>> run(List<DateRange> ranges) throws InterruptedException, java.io.IOException {
        Map<DateRange, Map<String, SiteResult>> results = new LinkedHashMap<>();
        int total = ranges.size() * sites.size() * destinations.size();
        int done = 0;
        LocalDate today = LocalDate.now();

        try (BrowserSession browser = new BrowserSession()) {
            search:
            for (DateRange range : ranges) {
                Map<String, SiteResult> perSite = new LinkedHashMap<>();
                results.put(range, perSite);
                for (FlightSite site : sites) {
                    List<Flight> flights = new ArrayList<>();
                    List<String> errors = new ArrayList<>();
                    for (String dest : destinations) {
                        if (cancelled.getAsBoolean()) {
                            log.accept("Stopped by user; exporting what was found so far.");
                            if (!flights.isEmpty()) perSite.put(site.name(), new SiteResult(site.name(), range, flights, null));
                            break search;
                        }
                        progress.step(done++, total);
                        if (range.from().isBefore(today)) {
                            errors.add("date in the past");
                            continue;
                        }
                        String url = site.searchUrl(ORIGIN, dest, range.from(), range.to());
                        log.accept(site.name() + "  MAD→" + dest + "  " + range.label());
                        try {
                            boolean confirm = askEveryTime.contains(site.name()) && !trusted.contains(site.name());
                            BrowserSession.PageRead page = browser.loadCards(url, Duration.ofSeconds(90), log, gate, confirm);
                            if (page.sawCheck()) {
                                trusted.remove(site.name());
                            } else if (confirm && !page.skipped() && !page.cards().isEmpty()) {
                                trusted.add(site.name());
                                log.accept("   " + site.name() + " passed without a human check: next pages are read automatically");
                            }
                            List<Flight> read = new ArrayList<>();
                            for (BrowserSession.RawCard c : page.cards()) {
                                String link = c.href() != null && c.href().startsWith("http") ? c.href() : url;
                                Flight f = CardParser.parse(site.name(), dest, c.text(), c.alts(), link,
                                        site.defaultAirline());
                                if (f != null) read.add(f);
                            }
                            log.accept("   " + read.size() + " offers read");
                            if (!read.isEmpty()) read = site.complete(browser, dest, read, log);
                            flights.addAll(read);
                            if (page.skipped()) errors.add(dest + ": skipped");
                            else if (page.cards().isEmpty()) errors.add(dest + ": no results");
                        } catch (InterruptedException e) {
                            throw e;
                        } catch (CdpBrowser.BrowserClosedException e) {
                            log.accept("The Chrome window was closed; exporting what was found so far.");
                            if (!flights.isEmpty()) perSite.put(site.name(), new SiteResult(site.name(), range, flights, null));
                            break search;
                        } catch (java.io.IOException | RuntimeException e) {
                            String msg = e.getMessage() == null ? e.toString() : e.getMessage().lines().findFirst().orElse("");
                            log.accept("   error: " + msg);
                            errors.add(dest + ": " + msg);
                        }
                        // be polite: a random pause between searches, like a person would take
                        Thread.sleep(ThreadLocalRandom.current().nextLong(4000, 9000));
                    }
                    String error = flights.isEmpty() ? String.join("; ", errors) : null;
                    perSite.put(site.name(), new SiteResult(site.name(), range, flights, error));
                }
            }
        }
        progress.step(total, total);
        return results;
    }
}
