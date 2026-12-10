package org.example.flyscrapper.model;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** A departure/return pair. */
public record DateRange(LocalDate from, LocalDate to) {

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd-MM-yyyy");

    /** "FROM 01-03-2027 TO 15-03-2027" */
    public String label() {
        return "FROM " + from.format(DMY) + " TO " + to.format(DMY);
    }

    /**
     * Every (day, day + interval) pair where both dates fall inside the month:
     * 1 -> 1+interval, 2 -> 2+interval, ... until the return would leave the month.
     */
    public static List<DateRange> forMonth(YearMonth month, int intervalDays) {
        List<DateRange> out = new ArrayList<>();
        for (int day = 1; day + intervalDays <= month.lengthOfMonth(); day++) {
            LocalDate from = month.atDay(day);
            out.add(new DateRange(from, from.plusDays(intervalDays)));
        }
        return out;
    }
}
