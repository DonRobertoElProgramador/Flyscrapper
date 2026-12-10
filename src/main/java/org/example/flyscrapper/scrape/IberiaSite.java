package org.example.flyscrapper.scrape;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

public class IberiaSite implements FlightSite {

    private static final DateTimeFormatter DD = DateTimeFormatter.ofPattern("dd");
    private static final DateTimeFormatter YYYYMM = DateTimeFormatter.ofPattern("yyyyMM");

    @Override
    public String name() {
        return "Iberia";
    }

    @Override
    public String searchUrl(String origin, String destination, LocalDate depart, LocalDate ret) {
        return "https://www.iberia.com/web/dispatchSearchFormFlights.do?menuId=IBIBOV&market=ES&language=es"
                + "&TRIP_TYPE=2&BEGIN_CITY_01=" + origin + "&END_CITY_01=" + destination
                + "&BEGIN_DAY_01=" + depart.format(DD) + "&BEGIN_MONTH_01=" + depart.format(YYYYMM)
                + "&BEGIN_YEAR_01=" + depart.getYear()
                + "&END_DAY_01=" + ret.format(DD) + "&END_MONTH_01=" + ret.format(YYYYMM)
                + "&END_YEAR_01=" + ret.getYear()
                + "&FARE_TYPE=R&ADT=1&CHD=0&INF=0&BNN=0&YTH=0&YCD=0&cabinType=N";
    }

    @Override
    public String defaultAirline() {
        return "Iberia";
    }
}
