# Flyscrapper

A small desktop app (pure Java, Swing) that helps plan a trip from **Madrid (MAD)** to **Japan**. You choose a month, a year and the trip length. The app searches several flight sites for every departure/return pair in that month and writes the results to Excel.

It is meant for personal trip planning. A real, visible Chrome window does the searching at a human pace, and you solve any "are you human?" check yourself.

## What it searches

| Site | Notes |
|------|-------|
| Skyscanner | Strict bot checks: by default you confirm the first page with **Read page**, then it reads by itself |
| Kayak | Offers that need a self-transfer are flagged ⚠ SELF-TRANSFER |
| eDreams | Uses the normal price, not the "Prime" members' price |
| Qatar Airways | Shows outbound and return on separate pages: the app reads both and adds the two prices |
| Iberia | Off by default (its search link currently answers "not found") |

Destination airports default to **NRT, HND, KIX** (Tokyo Narita, Tokyo Haneda, Osaka Kansai) and can be changed in the window.

## Requirements

- **JDK 22** or newer
- **Google Chrome** installed. If it isn't found automatically, set `FLYSCRAPPER_CHROME` to its path.
- Excel or LibreOffice Calc to open the results

## Build and run

```bash
./gradlew fatJar                                   # Windows: gradlew.bat fatJar
java -jar build/libs/FlyScrapper-1.0-SNAPSHOT-all.jar
```

Or run it straight from Gradle: `./gradlew run`

Run the tests with `./gradlew test`.

## How to use it

1. Pick the **month**, **year** and **interval** (trip length in days). The window shows how many date combinations and searches that means.
   - Example: March with 14 days gives 1→15, 2→16 … 17→31. Both dates always fall inside the month.
2. Tick the **websites** to search and edit the **Japan airports** if you like.
3. **Confirm first page:** for the ticked sites you press **Read page** on the first results page. After that, pages are read automatically, and it asks again only if a human check comes back.
4. Press **Generate excel**. A Chrome window opens and goes through the searches.
   - If a site shows a human check, solve it in Chrome, wait for the results, then press **Read page** in the app.
   - **Read page** reads the page now; **Skip** moves to the next search.
   - **Stop** ends the search and exports what was found so far.
   - Don't change the search in Chrome: what's on screen is saved under the dates the app searched for. Closing pop-ups or reloading is fine.
5. When it finishes, choose where to save. Two files are written:
   - `Japan_flights_<month>_<N>days.xlsx`: the summary
   - `Japan_flights_<month>_<N>days_raw.xlsx`: every offer that was read, one per row, with clickable links and the original page text

The Chrome profile is kept in `~/.flyscrapper/browser-profile`, so cookies and consent choices carry over between runs.

## The summary file

**Top lines:** the best offers across the whole month. Each one lists price, dates with weekday, site, airline, times, durations, stops and total travel time.

- Cheapest, with and without self-transfers
- Fastest (least total travel time), with and without self-transfers
- The same four, but only for trips that start **and** end Monday–Thursday (no Friday, Saturday or Sunday)
- Cheapest direct flight (no stops in either direction)

Only real round trips count: an offer needs a known return flight, and its price must be outbound + return.

**Table:** one row per date pair (`FROM DD-MM-YYYY TO DD-MM-YYYY`). Each site has two columns:

- **Cheaper**: the cheapest round trip
- **Faster (less time)**: the round trip with the least total travel time

Each cell has one item per line: round-trip price, airline, outbound and return times, durations, stops, total time, flight numbers and link. When the cheapest offer is also the fastest, both cells are **soft green**.

## Self-transfer?

A self-transfer is made of separate tickets that the site joins together. You collect and recheck your bags, may have to change airport, and pass immigration in the connecting country. No one rebooks you if the first flight is late. These offers are often the cheapest, which is why the summary lists them separately.

## How it works (briefly)

- Chrome is started as a normal process with its DevTools port open. There is no Selenium and no ChromeDriver, so the browser doesn't carry automation markers that make sites treat it as a bot.
- The app only opens URLs, accepts cookie banners and reads page text. Results are recognised by their text (prices, `14h 35m`, `1 escala`, clock times), not by CSS classes, so small site redesigns don't break it.
- Searches are spaced a few seconds apart.

## Project layout

```
src/main/java/org/example/flyscrapper/
  App.java                 entry point
  ui/MainWindow.java       the window
  scrape/                  Chrome control, sites, text parser, search loop
  excel/ExcelWriter.java   summary and raw workbooks
  model/                   Flight, DateRange, SiteResult
  Probe.java               developer tool: one live search per site (./gradlew probe -Psite=kayak)
```

## Disclaimer

For personal use only. Prices and availability come from third-party sites and can change at any moment; always check them on the site before booking. Respect each site's terms of use.
