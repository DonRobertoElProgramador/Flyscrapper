package org.example.flyscrapper;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.example.flyscrapper.excel.ExcelWriter;
import org.example.flyscrapper.model.DateRange;
import org.example.flyscrapper.model.Flight;
import org.example.flyscrapper.model.SiteResult;
import org.example.flyscrapper.scrape.CardParser;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class CoreTest {

    @Test
    void dateRangesStayInsideMonth() {
        List<DateRange> r = DateRange.forMonth(YearMonth.of(2027, 3), 14);
        assertEquals(17, r.size());                       // 1→15 … 17→31
        assertEquals(LocalDate.of(2027, 3, 1), r.getFirst().from());
        assertEquals(LocalDate.of(2027, 3, 15), r.getFirst().to());
        assertEquals(LocalDate.of(2027, 3, 31), r.getLast().to());
        assertEquals("FROM 01-03-2027 TO 15-03-2027", r.getFirst().label());
        assertTrue(DateRange.forMonth(YearMonth.of(2027, 2), 28).isEmpty());
    }

    @Test
    void parsesSkyscannerStyleCard() {
        String text = """
                Turkish Airlines
                10:35
                MAD
                16 h 35
                1 escala
                09:10+1
                NRT
                21:45
                NRT
                19 h 20
                1 escala
                11:05+1
                MAD
                3 ofertas desde
                1.234 €
                Seleccionar""";
        Flight f = CardParser.parse("Skyscanner", "NRT", text, List.of("Turkish Airlines"), "https://x", null);
        assertNotNull(f);
        assertEquals(1234.0, f.price());
        assertEquals("Turkish Airlines", f.airline());
        assertEquals("10:35", f.outboundDeparture());
        assertEquals("09:10+1", f.outboundArrival());
        assertEquals(Duration.ofHours(16).plusMinutes(35), f.outboundDuration());
        assertEquals(Duration.ofHours(19).plusMinutes(20), f.returnDuration());
        assertEquals(1, f.outboundStops());
        assertEquals(1, f.returnStops());
    }

    @Test
    void parsesDirectAirlineCardWithFlightNumbers() {
        String text = "IB 281 Directo 13:00 14h 05min 09:05 +1 Economy 899,50 € Business 3.450,00 €";
        Flight f = CardParser.parse("Iberia", "NRT", text, List.of(), null, "Iberia");
        assertNotNull(f);
        assertEquals(899.50, f.price());
        assertEquals(0, f.outboundStops());
        assertEquals(List.of("IB281"), f.flightNumbers());
        assertEquals(Duration.ofHours(14).plusMinutes(5), f.outboundDuration());
    }

    @Test
    void greenWhenCheapestIsAlsoFastest() {
        DateRange d = new DateRange(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 15));
        Flight cheapFast = flight(700, 14, 15);
        Flight slow = flight(900, 30, 30);
        SiteResult green = new SiteResult("S", d, List.of(cheapFast, slow), null);
        assertTrue(green.cheapestIsFastest());
        assertSame(cheapFast, green.fastest());

        Flight cheapSlow = flight(500, 25, 25);
        SiteResult notGreen = new SiteResult("S", d, List.of(cheapFast, cheapSlow), null);
        assertFalse(notGreen.cheapestIsFastest());
        assertSame(cheapSlow, notGreen.cheapest());

        XSSFWorkbook wb = ExcelWriter.build(Map.of(d, Map.of("S", green)), List.of("S"));
        var sheet = wb.getSheet("Flights");
        assertEquals("FROM 01-03-2027 TO 15-03-2027", sheet.getRow(12).getCell(0).getStringCellValue());
        assertEquals("Cheaper", sheet.getRow(11).getCell(1).getStringCellValue());
        assertTrue(sheet.getRow(12).getCell(1).getStringCellValue().startsWith("Price (round trip): 700"));
        assertEquals("Faster (less time)", sheet.getRow(11).getCell(2).getStringCellValue());
        assertEquals(1, ExcelWriter.buildRaw(Map.of(d, Map.of("S", green))).getSheet("All offers").getRow(2).getCell(1)
                .getStringCellValue().length() > 0 ? 1 : 0);
    }

    @Test
    void parsesKayakCardIgnoringLayoverTimes() {
        String text = """
                11:05 – 15:10+1
                MADAdolfo Suárez Madrid-Barajas
                -
                NRTInternacional de Narita
                1 escala
                TFU
                 Escala de 3h 35m en Chengdu Tianfu Intl
                20h 05m
                17:20 – 7:25+1
                NRTInternacional de Narita
                -
                MADAdolfo Suárez Madrid-Barajas
                1 escala
                AUH
                 Escala de 1h 55m en Abu Dabi Aeropuerto Internacional Zayed
                22h 05m
                Sichuan Airlines, Etihad Airways
                1
                0
                825 €
                Clase Economy + Economy Basic
                Seleccionar""";
        Flight f = CardParser.parse("Kayak", "NRT", text, List.of(), null, null);
        assertEquals(825.0, f.price());
        assertEquals(Duration.ofHours(20).plusMinutes(5), f.outboundDuration());
        assertEquals(Duration.ofHours(22).plusMinutes(5), f.returnDuration());
        assertEquals("11:05", f.outboundDeparture());
        assertEquals("15:10+1", f.outboundArrival());
        assertEquals("17:20", f.returnDeparture());
        assertEquals(1, f.returnStops());
    }

    @Test
    void parsesEdreamsCardWithNormalPriceNotPrime() {
        String text = """
                IDA
                · Qatar Airways
                Maleta facturada incluida
                08:15
                19 h 40 min
                1 cambio
                11:55
                +1
                MAD Madrid, Adolfo S...
                NRT Tokio, Narita In...
                VUELTA
                · Qatar Airways
                Maleta facturada incluida
                16:55
                21 h 40 min
                1 cambio
                06:35
                +1
                NRT Tokio, Narita In...
                MAD Madrid, Adolfo S...
                Precio sin descuento
                1018 €
                tarifa por pasajero/a
                Precio con descuento
                Prueba gratis de 15 días, después 10,99 €/mes durante 12 meses
                1018 €
                917 €
                tarifa Prime por pasajero/a
                Ahorra 101 € en total""";
        Flight f = CardParser.parse("eDreams", "NRT", text, List.of(), null, null);
        assertEquals(1018.0, f.price());
        assertEquals("Qatar Airways", f.airline());
        assertEquals(1, f.outboundStops());
        assertEquals(1, f.returnStops());
        assertEquals("11:55+1", f.outboundArrival());
        assertEquals(Duration.ofHours(21).plusMinutes(40), f.returnDuration());
    }

    @Test
    void qatarStopsAndDurationOnOneLine() {
        String text = "QsuiteWi-Fi Starlink\n08:15\nMAD\n1 escala, 19h 40m\n11:55+1\nNRT\nTurista\n433 €\nBusiness\n2.423 €";
        Flight f = CardParser.parse("Qatar Airways", "NRT", text, List.of("QR"), null, "Qatar Airways");
        assertEquals(433.0, f.price());
        assertEquals(Duration.ofHours(19).plusMinutes(40), f.outboundDuration());
        assertEquals(1, f.outboundStops());
        assertEquals("Qatar Airways", f.airline());
    }

    @Test
    void bestLinesSkipOutboundOnlyWeekendsAndSelfTransfers() {
        // 2027-03-01 is a Monday; 2027-03-05 is a Friday
        DateRange monToMon = new DateRange(LocalDate.of(2027, 3, 1), LocalDate.of(2027, 3, 15));
        DateRange friToFri = new DateRange(LocalDate.of(2027, 3, 5), LocalDate.of(2027, 3, 19));
        Flight outboundOnly = flight(300, 10, 0).withReturn(null, null, null, -1, List.of(), 300,
                "(return not read: price is OUTBOUND ONLY)");
        Flight selfTransfer = new Flight("S", "NRT", 400, "X + Y ⚠ SELF-TRANSFER (...)", "10:00", "08:00",
                Duration.ofHours(30), "12:00", "18:00", Duration.ofHours(30), 2, 2, List.of(), null, "raw");
        Flight weekendCheap = flight(500, 20, 20);
        Flight weekdayFast = flight(1200, 14, 14);
        Flight weekdayCheap = flight(800, 25, 25);
        Flight direct = new Flight("S", "NRT", 1300, "Iberia", "20:20", "18:30+1", Duration.ofHours(14),
                "22:10", "05:45+1", Duration.ofHours(15), 0, 0, List.of(), null, "raw");
        Map<DateRange, Map<String, SiteResult>> res = new java.util.LinkedHashMap<>();
        res.put(monToMon, Map.of("S", new SiteResult("S", monToMon,
                List.of(outboundOnly, selfTransfer, weekdayFast, weekdayCheap, direct), null)));
        res.put(friToFri, Map.of("S", new SiteResult("S", friToFri, List.of(weekendCheap), null)));

        var sheet = ExcelWriter.build(res, List.of("S")).getSheet("Flights");
        java.util.function.IntFunction<String> line = r -> sheet.getRow(r).getCell(1).getStringCellValue();
        assertTrue(line.apply(0).startsWith("400"));     // cheapest, self-transfer allowed
        assertTrue(line.apply(1).startsWith("500"));     // cheapest without self-transfer (a Friday)
        assertTrue(line.apply(2).startsWith("1,200"));   // fastest
        assertTrue(line.apply(3).startsWith("1,200"));
        assertTrue(line.apply(4).startsWith("400"));     // cheapest Mon-Thu, self-transfer allowed
        assertTrue(line.apply(5).startsWith("800"));     // cheapest Mon-Thu, no self-transfer
        assertTrue(line.apply(6).startsWith("1,200"));
        assertTrue(line.apply(7).startsWith("1,200"));
        assertTrue(line.apply(8).startsWith("1,300"));   // cheapest direct
        assertEquals("Cheapest (self-transfer allowed):", sheet.getRow(0).getCell(0).getStringCellValue());
        assertEquals("Dates", sheet.getRow(10).getCell(0).getStringCellValue());
    }

    private static Flight flight(double price, int outH, int retH) {
        return new Flight("S", "NRT", price, "X", "10:00", "08:00", Duration.ofHours(outH),
                "12:00", "18:00", Duration.ofHours(retH), 1, 1, List.of(), "https://example.com", "raw text");
    }
}
