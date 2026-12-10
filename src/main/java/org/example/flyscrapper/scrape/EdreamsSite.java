package org.example.flyscrapper.scrape;

import java.time.LocalDate;

public class EdreamsSite implements FlightSite {

    @Override
    public String name() {
        return "eDreams";
    }

    @Override
    public String searchUrl(String origin, String destination, LocalDate depart, LocalDate ret) {
        return "https://www.edreams.es/travel/#results/type=R;dep=" + depart + ";from=" + origin + ";to=" + destination
                + ";ret=" + ret + ";collectionmethod=false;airlinescodes=false;internalSearch=true";
    }
}
