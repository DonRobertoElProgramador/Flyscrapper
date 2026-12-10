package org.example.flyscrapper.scrape;

import java.time.LocalDate;

public class KayakSite implements FlightSite {

    @Override
    public String name() {
        return "Kayak";
    }

    @Override
    public String searchUrl(String origin, String destination, LocalDate depart, LocalDate ret) {
        return "https://www.kayak.es/flights/" + origin + "-" + destination + "/" + depart + "/" + ret + "?sort=price_a";
    }
}
