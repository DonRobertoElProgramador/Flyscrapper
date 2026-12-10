package org.example.flyscrapper;

import org.example.flyscrapper.scrape.*;
import java.time.*;
import java.util.*;

/** Temporary: one live search per site, prints what was read. */
public class Probe {
    public static void main(String[] a) throws Exception {
        List<FlightSite> sites = new ArrayList<>(List.of(new SkyscannerSite(), new KayakSite(), new EdreamsSite(), new QatarSite(), new IberiaSite()));
        if (a.length > 0) sites.removeIf(s -> !s.name().toLowerCase().startsWith(a[0]));
        LocalDate d1 = LocalDate.of(2027, 3, 1), d2 = LocalDate.of(2027, 3, 15);
        try (BrowserSession b = new BrowserSession()) {
            for (FlightSite s : sites) {
                String url = s.searchUrl("MAD", "NRT", d1, d2);
                System.out.println("=== " + s.name() + " " + url);
                UserGate auto = new UserGate() {
                    public void show(String m) { }
                    public Choice poll() { return null; }
                    public Choice await(String m) { System.out.println("GATE: " + m + " (auto-reading)"); return Choice.READ; }
                    public void hide() { }
                };
                var cards = b.loadCards(url, Duration.ofSeconds(80), System.out::println, auto, false).cards();
                System.out.println("cards=" + cards.size() + " finalUrl=" + b.currentUrl());
                for (int i = 0; i < Math.min(3, cards.size()); i++) {
                    var c = cards.get(i);
                    System.out.println("--- card " + i + " alts=" + c.alts() + " href=" + c.href());
                    System.out.println(c.text().replace("\n", " | "));
                    System.out.println("PARSED: " + CardParser.parse(s.name(), "NRT", c.text(), c.alts(), c.href(), s.defaultAirline()));
                }
                List<org.example.flyscrapper.model.Flight> fl = new ArrayList<>();
                for (var c : cards) { var f = CardParser.parse(s.name(), "NRT", c.text(), c.alts(), c.href(), s.defaultAirline()); if (f != null) fl.add(f); }
                fl = s.complete(b, "NRT", fl, System.out::println);
                fl.stream().sorted(Comparator.comparingDouble(org.example.flyscrapper.model.Flight::price)).limit(3)
                        .forEach(f -> System.out.println("FINAL: " + f.price() + " € | " + f.airline() + " | out " + f.outboundDeparture() + "-" + f.outboundArrival() + " " + f.outboundDuration() + " stops " + f.outboundStops() + " | ret " + f.returnDeparture() + "-" + f.returnArrival() + " " + f.returnDuration() + " stops " + f.returnStops() + " | link " + f.link()));
                if (cards.isEmpty()) {
                    String t = b.pageText();
                    System.out.println("PAGE TEXT: " + t.substring(0, Math.min(2500, t.length())).replace("\n", " | "));
                }
            }
        }
    }
}
