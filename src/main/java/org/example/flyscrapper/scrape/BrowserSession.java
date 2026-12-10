package org.example.flyscrapper.scrape;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Loads result pages in a plain, visible Chrome window ({@link CdpBrowser}) and reads the result cards.
 * If a site shows a human check, you solve it in that window and press "Read page" in the app.
 * The browser profile is kept in ~/.flyscrapper/browser-profile, so cookies and consent choices
 * survive between runs.
 */
public class BrowserSession implements AutoCloseable {

    /** Finds result cards: the smallest elements that contain a price, a duration and two clock times. */
    private static final String EXTRACT_JS = """
            const PRICE = /\\d[\\d.,\\u00a0\\u202f ]*\\s?€|€\\s?\\d/;
            const DUR = /(^|[^\\d:])\\d{1,2}\\s?h(\\s?\\d{1,2})?(\\s?min)?([^a-zA-Z\\d]|$)/i;
            const TIME = /(^|[^\\d:])([01]?\\d|2[0-3]):[0-5]\\d([^\\d:]|$)/g;
            const SPONSORED = /patrocinad|sponsored|anuncio/i;
            const isCard = t => t && t.length < 2500 && PRICE.test(t) && DUR.test(t)
                                && ((t.match(TIME) || []).length >= 2);
            const cands = [];
            for (const e of document.querySelectorAll('div,li,article,section,a,button,tr,tbody,table')) {
                if (!e.offsetParent && e.tagName !== 'BODY') continue;      // hidden
                // filter panels (price / time sliders) are not offers
                if (e.closest('aside,[role=complementary],[class*=filter i],[class*=Filter]')) continue;
                if (e.querySelector('[role=slider],input[type=range]')) continue;
                const t = e.innerText;
                if (isCard(t)) cands.push(e);
            }
            const cards = cands.filter(e => !cands.some(o => o !== e && e.contains(o)));
            return cards.filter(e => !SPONSORED.test(e.innerText)).slice(0, 80).map(e => {
                const alts = [];
                e.querySelectorAll('img[alt],[aria-label] img,img[title],[role=img][aria-label]').forEach(i =>
                    alts.push(i.getAttribute('alt') || i.getAttribute('title') || i.getAttribute('aria-label') || ''));
                let a = e.closest('a[href]') || e.querySelector('a[href]');
                return { text: e.innerText, alts: alts, href: a ? a.href : null };
            });
            """;

    private static final String CONSENT_JS = """
            const ids = ['#onetrust-accept-btn-handler', '#acceptCookieButton', '#didomi-notice-agree-button',
                         'button[data-testid=acceptCookieButton]'];
            for (const s of ids) { const b = document.querySelector(s); if (b && b.offsetParent) { b.click(); return true; } }
            const re = /^\\s*(aceptar|aceptar todo|aceptar todas|aceptar todas las cookies|aceptar cookies|accept|accept all|accept all cookies|permitir todas|ok)\\s*$/i;
            for (const b of document.querySelectorAll('button,a[role=button]')) {
                if (b.offsetParent && re.test(b.innerText || '')) { b.click(); return true; }
            }
            return false;
            """;

    private static final String STATE_JS = """
            const t = (document.body ? document.body.innerText : '').slice(0, 20000);
            // only checks you can see count: many sites load an invisible reCAPTCHA in the background
            const shown = e => { const r = e.getBoundingClientRect(); return r.width > 60 && r.height > 60
                                 && getComputedStyle(e).visibility !== 'hidden'; };
            const captcha = [...document.querySelectorAll('#px-captcha, iframe[src*=captcha], iframe[title*=captcha i], #challenge-form')].some(shown)
                 || /pulsa y mant[eé]n|press (&|and) hold|are you a (person|robot|human)|no eres un robot|verifica que eres|access denied|acceso denegado/i.test(t);
            const empty = /no (hemos encontrado|hay) (ning[uú]n )?vuelos|no se han encontrado vuelos|no flights found|no hay disponibilidad|sin disponibilidad|no results/i.test(t);
            return { captcha: captcha, empty: empty };
            """;

    private final CdpBrowser browser;

    public BrowserSession() throws IOException, InterruptedException {
        browser = new CdpBrowser();
    }

    public record RawCard(String text, List<String> alts, String href) {
    }

    /** What one page gave: the cards, and whether a human check showed up on the way. */
    public record PageRead(List<RawCard> cards, boolean sawCheck, boolean skipped) {
    }

    /**
     * Opens the URL and reads the result cards once the list stops growing.
     * <ul>
     *   <li>{@code confirm}: once the results are there, waits for you to press "Read page" (or "Skip").</li>
     *   <li>A human check on screen always waits for you.</li>
     *   <li>While it waits for results, "Read page" reads at once and "Skip" moves on.</li>
     * </ul>
     */
    public PageRead loadCards(String url, Duration timeout, Consumer<String> log, UserGate gate,
                              boolean confirm) throws IOException, InterruptedException {
        if (url.contains("#")) {
            // only the part after # would change: go through a blank page so the site really searches again
            browser.navigate("about:blank");
            Thread.sleep(500);
        }
        browser.navigate(url);
        gate.show("Reading automatically when the results are complete. Read page = read now, Skip = next search.");
        try {
            long start = System.currentTimeMillis();
            long deadline = start + timeout.toMillis();
            int lastCount = -1;
            int stablePolls = 0;
            boolean sawCheck = false;
            List<RawCard> cards = List.of();

            while (System.currentTimeMillis() < deadline) {
                for (int i = 0; i < 10; i++) {                  // 2.5 s, but react to the buttons quickly
                    Thread.sleep(250);
                    UserGate.Choice c = gate.poll();
                    if (c == UserGate.Choice.SKIP) return new PageRead(List.of(), sawCheck, true);
                    if (c == UserGate.Choice.READ) return new PageRead(extract(), sawCheck, false);
                }
                browser.eval(wrap(CONSENT_JS));
                JsonElement state = browser.eval(wrap(STATE_JS));
                if (state == null || !state.isJsonObject()) continue;              // page still navigating
                if (state.getAsJsonObject().get("captcha").getAsBoolean()) {
                    sawCheck = true;
                    log.accept("   ⚠ Human check on screen: solve it in Chrome, then press Read page (or Skip).");
                    UserGate.Choice c = gate.await(
                            "Solve the human check in Chrome. When the results are on screen, press Read page.");
                    return c == UserGate.Choice.SKIP ? new PageRead(List.of(), true, true)
                            : new PageRead(extract(), true, false);
                }
                cards = extract();
                if (cards.isEmpty() && state.getAsJsonObject().get("empty").getAsBoolean()
                        && System.currentTimeMillis() - start > 8000) {
                    return new PageRead(List.of(), sawCheck, false);
                }
                if (!cards.isEmpty() && cards.size() == lastCount) {
                    // result lists keep growing for a while: wait for three equal reads, at least 15 s in
                    if (++stablePolls >= 3 && System.currentTimeMillis() - start > 15000) break;
                } else {
                    stablePolls = 0;
                }
                lastCount = cards.size();
            }
            if (cards.isEmpty()) {
                log.accept("   Nothing recognised on the page yet.");
                UserGate.Choice c = gate.await("No results were recognised. Fix the page in Chrome (reload, close"
                        + " pop-ups) and press Read page, or Skip.");
                return c == UserGate.Choice.SKIP ? new PageRead(List.of(), sawCheck, true)
                        : new PageRead(extract(), sawCheck, false);
            }
            if (confirm) {
                log.accept("   " + cards.size() + " results on screen: check them and press Read page.");
                UserGate.Choice c = gate.await("Check the results in Chrome and press Read page"
                        + " (after this one, the site is read automatically).");
                return c == UserGate.Choice.SKIP ? new PageRead(List.of(), sawCheck, true)
                        : new PageRead(extract(), sawCheck, false);
            }
            return new PageRead(cards, sawCheck, false);
        } finally {
            gate.hide();
        }
    }

    /** Reads the cards of the page as it is now (no navigation). */
    public List<RawCard> readNow() throws IOException, InterruptedException {
        return extract();
    }

    /** Runs JavaScript in the page (a function body that may {@code return} a value). */
    public JsonElement run(String functionBody) throws IOException, InterruptedException {
        return browser.eval(wrap(functionBody));
    }

    private List<RawCard> extract() throws IOException, InterruptedException {
        JsonElement raw = browser.eval(wrap(EXTRACT_JS));
        List<RawCard> cards = new ArrayList<>();
        if (raw == null || !raw.isJsonArray()) return cards;
        for (JsonElement el : raw.getAsJsonArray()) {
            JsonObject m = el.getAsJsonObject();
            List<String> alts = new ArrayList<>();
            if (m.has("alts")) m.getAsJsonArray("alts").forEach(a -> alts.add(a.isJsonNull() ? "" : a.getAsString()));
            String href = m.has("href") && !m.get("href").isJsonNull() ? m.get("href").getAsString() : null;
            cards.add(new RawCard(m.get("text").getAsString(), alts, href));
        }
        return cards;
    }

    private static String wrap(String functionBody) {
        return "(() => {" + functionBody + "})()";
    }

    /** Text of the whole page, for diagnostics when nothing was found. */
    public String pageText() {
        try {
            JsonElement t = browser.eval("document.body ? document.body.innerText : ''");
            return t == null ? "" : t.getAsString();
        } catch (Exception e) {
            return "";
        }
    }

    public String currentUrl() {
        return browser.currentUrl();
    }

    @Override
    public void close() {
        browser.close();
    }
}
