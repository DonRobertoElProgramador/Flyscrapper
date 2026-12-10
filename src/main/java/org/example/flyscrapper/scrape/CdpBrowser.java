package org.example.flyscrapper.scrape;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A normal Chrome window, started as a plain process (no ChromeDriver, no Selenium, no automation flags).
 * <p>
 * The app talks to it through Chrome's own DevTools port, and only to open a URL and to read the page
 * text. It never enables the DevTools domains that bot detectors look for, so the browser looks like
 * the one you use every day, and a human check you solve by hand counts.
 */
public class CdpBrowser implements AutoCloseable {

    private static final Gson GSON = new Gson();

    private final Process process;
    private final int port;
    private final HttpClient http = HttpClient.newHttpClient();
    private final AtomicInteger ids = new AtomicInteger();
    private final Map<Integer, CompletableFuture<JsonObject>> pending = new ConcurrentHashMap<>();
    private WebSocket ws;

    public CdpBrowser() throws IOException, InterruptedException {
        port = freePort();
        Path profile = Path.of(System.getProperty("user.home"), ".flyscrapper", "browser-profile");
        Files.createDirectories(profile);
        List<String> cmd = new ArrayList<>(List.of(chromeBinary(),
                "--remote-debugging-port=" + port,
                "--remote-allow-origins=http://127.0.0.1:" + port,
                "--user-data-dir=" + profile,
                "--no-first-run", "--no-default-browser-check",
                "--window-size=1400,1000", "--lang=es-ES",
                "about:blank"));
        process = new ProcessBuilder(cmd).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();

        long deadline = System.currentTimeMillis() + 20_000;
        while (true) {
            try {
                get("/json/version");
                break;
            } catch (IOException e) {
                if (!process.isAlive()) {
                    throw new IOException("Chrome exited at start-up. Is another FlyScrapper Chrome window still open?");
                }
                if (System.currentTimeMillis() > deadline) throw new IOException("Chrome did not start in 20 s");
                Thread.sleep(300);
            }
        }
        attach();
    }

    /** Opens the URL in the app's tab. */
    public void navigate(String url) throws IOException, InterruptedException {
        JsonObject p = new JsonObject();
        p.addProperty("url", url);
        call("Page.navigate", p);
    }

    /**
     * Runs a JavaScript expression in the page and returns its value as JSON
     * (null when the page was navigating and nothing could be read).
     */
    public JsonElement eval(String expression) throws IOException, InterruptedException {
        JsonObject p = new JsonObject();
        p.addProperty("expression", expression);
        p.addProperty("returnByValue", true);
        JsonObject r = call("Runtime.evaluate", p);
        if (r.has("exceptionDetails")) return null;
        JsonObject res = r.getAsJsonObject("result");
        return res == null ? null : res.get("value");
    }

    public String currentUrl() {
        try {
            JsonElement v = eval("location.href");
            return v == null ? "" : v.getAsString();
        } catch (Exception e) {
            return "";
        }
    }

    public boolean isAlive() {
        return process.isAlive();
    }

    // ---------------------------------------------------------------- internals

    private JsonObject call(String method, JsonObject params) throws IOException, InterruptedException {
        for (int attempt = 0; ; attempt++) {
            try {
                return send(method, params);
            } catch (IOException e) {
                // the tab was closed or crashed: pick up another tab, or open one
                if (attempt >= 1 || !process.isAlive()) throw new BrowserClosedException();
                attach();
            }
        }
    }

    private JsonObject send(String method, JsonObject params) throws IOException, InterruptedException {
        int id = ids.incrementAndGet();
        JsonObject msg = new JsonObject();
        msg.addProperty("id", id);
        msg.addProperty("method", method);
        msg.add("params", params);
        CompletableFuture<JsonObject> f = new CompletableFuture<>();
        pending.put(id, f);
        try {
            ws.sendText(GSON.toJson(msg), true).get(10, TimeUnit.SECONDS);
            JsonObject resp = f.get(30, TimeUnit.SECONDS);
            if (resp.has("error")) throw new IOException(method + ": " + resp.get("error"));
            return resp.has("result") ? resp.getAsJsonObject("result") : new JsonObject();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            throw new IOException(method + " failed: " + e.getMessage(), e);
        } finally {
            pending.remove(id);
        }
    }

    private void attach() throws IOException, InterruptedException {
        if (ws != null) ws.abort();
        String wsUrl = null;
        JsonArray targets = JsonParser.parseString(get("/json/list")).getAsJsonArray();
        for (JsonElement t : targets) {
            JsonObject o = t.getAsJsonObject();
            if ("page".equals(o.get("type").getAsString()) && o.has("webSocketDebuggerUrl")) {
                wsUrl = o.get("webSocketDebuggerUrl").getAsString();
                break;
            }
        }
        if (wsUrl == null) {
            HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/json/new?about:blank"))
                    .PUT(HttpRequest.BodyPublishers.noBody()).build();
            String body = http.send(req, HttpResponse.BodyHandlers.ofString()).body();
            wsUrl = JsonParser.parseString(body).getAsJsonObject().get("webSocketDebuggerUrl").getAsString();
        }
        ws = http.newWebSocketBuilder().buildAsync(URI.create(wsUrl), new Listener()).join();
    }

    private String get(String path) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(5)).build();
        try {
            return http.send(req, HttpResponse.BodyHandlers.ofString()).body();
        } catch (java.net.ConnectException e) {
            throw new IOException(e);
        }
    }

    private final class Listener implements WebSocket.Listener {
        private final StringBuilder buf = new StringBuilder();

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            buf.append(data);
            if (last) {
                String text = buf.toString();
                buf.setLength(0);
                try {
                    JsonObject o = JsonParser.parseString(text).getAsJsonObject();
                    if (o.has("id")) {
                        CompletableFuture<JsonObject> f = pending.get(o.get("id").getAsInt());
                        if (f != null) f.complete(o);
                    }
                } catch (RuntimeException ignored) {
                    // not a reply to us
                }
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            failAll(new IOException("tab closed"));
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            failAll(new IOException(error));
        }

        private void failAll(IOException e) {
            pending.values().forEach(f -> f.completeExceptionally(e));
        }
    }

    private static int freePort() throws IOException {
        try (ServerSocket s = new ServerSocket(0)) {
            return s.getLocalPort();
        }
    }

    private static String chromeBinary() throws IOException {
        String override = System.getenv("FLYSCRAPPER_CHROME");
        if (override != null && !override.isBlank()) return override;
        String os = System.getProperty("os.name").toLowerCase();
        List<String> candidates = new ArrayList<>();
        if (os.contains("win")) {
            for (String env : List.of("PROGRAMFILES", "PROGRAMFILES(X86)", "LOCALAPPDATA")) {
                String base = System.getenv(env);
                if (base != null) candidates.add(base + "\\Google\\Chrome\\Application\\chrome.exe");
            }
        } else if (os.contains("mac")) {
            candidates.add("/Applications/Google Chrome.app/Contents/MacOS/Google Chrome");
        } else {
            for (String n : List.of("google-chrome", "google-chrome-stable", "chromium", "chromium-browser")) {
                for (String dir : System.getenv().getOrDefault("PATH", "/usr/bin").split(":")) {
                    candidates.add(dir + "/" + n);
                }
            }
        }
        for (String c : candidates) {
            if (Files.isExecutable(Path.of(c))) return c;
        }
        throw new IOException("Google Chrome was not found. Set FLYSCRAPPER_CHROME to its path.");
    }

    /** The user closed the Chrome window. */
    public static class BrowserClosedException extends IOException {
        public BrowserClosedException() {
            super("The Chrome window was closed");
        }
    }

    @Override
    public void close() {
        if (ws != null) ws.abort();
        process.destroy();
        try {
            if (!process.waitFor(5, TimeUnit.SECONDS)) process.destroyForcibly();
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        }
    }
}
