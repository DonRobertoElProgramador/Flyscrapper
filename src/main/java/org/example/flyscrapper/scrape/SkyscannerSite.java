package org.example.flyscrapper.scrape;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public class SkyscannerSite implements FlightSite {

    private static final DateTimeFormatter YYMMDD = DateTimeFormatter.ofPattern("yyMMdd");

    @Override
    public String name() {
        return "Skyscanner";
    }

    @Override
    public String searchUrl(String origin, String destination, LocalDate depart, LocalDate ret) {
        return "https://www.skyscanner.es/transporte/vuelos/"
                + origin.toLowerCase(Locale.ROOT) + "/" + destination.toLowerCase(Locale.ROOT) + "/"
                + depart.format(YYMMDD) + "/" + ret.format(YYMMDD)
                + "/?adultsv2=1&cabinclass=economy&childrenv2=&rtn=1&preferdirects=false";
    }
}
