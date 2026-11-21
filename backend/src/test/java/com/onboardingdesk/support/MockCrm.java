package com.onboardingdesk.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

/**
 * Starts the repository's mock CRM (node mock-crm/server.mjs) as a process for tests, with the clock the README uses.
 * Tests call {@link #available()} first and skip themselves when node or the mock isn't there.
 */
public final class MockCrm {
    public static final String NOW = "2026-11-10T03:00:00Z";
    public static final String TOKEN = "dev-crm-token-7f3a9c2e";

    private static MockCrm shared;

    private final Process process;
    private final String url;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final ObjectMapper json = new ObjectMapper();

    private MockCrm(Process process, String url) {
        this.process = process;
        this.url = url;
    }

    public static boolean available() {
        if (serverScript() == null) return false;
        try {
            Process p = new ProcessBuilder("node", "--version").redirectErrorStream(true).start();
            return p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0;
        } catch (IOException | InterruptedException e) {
            return false;
        }
    }

    /** One mock for the whole test run; stopped when the JVM exits. */
    public static synchronized MockCrm shared() {
        if (shared == null) {
            shared = start();
            Runtime.getRuntime().addShutdownHook(new Thread(shared::stop));
        }
        return shared;
    }

    static MockCrm start() {
        try {
            int port;
            try (ServerSocket s = new ServerSocket(0)) {
                port = s.getLocalPort();
            }
            Process p = new ProcessBuilder("node", serverScript().toString(), "--port", String.valueOf(port),
                    "--latency", "0", "--now", NOW).redirectErrorStream(true).start();
            BufferedReader out = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            String line = out.readLine();
            if (line == null || !line.contains("listening")) {
                p.destroyForcibly();
                throw new IllegalStateException("The mock CRM did not start: " + line);
            }
            Thread drain = new Thread(() -> {
                try {
                    while (out.readLine() != null) { /* keep the pipe empty */ }
                } catch (IOException ignored) {
                }
            });
            drain.setDaemon(true);
            drain.start();
            return new MockCrm(p, "http://127.0.0.1:" + port);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path serverScript() {
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 4 && dir != null; i++, dir = dir.getParent()) {
            Path candidate = dir.resolve("mock-crm").resolve("server.mjs");
            if (Files.exists(candidate)) return candidate;
        }
        return null;
    }

    public String url() {
        return url;
    }

    public void stop() {
        process.destroy();
    }

    // ------------------------------------------------------------ admin endpoints (not counted)

    public void reset() {
        post("/_admin/reset", "{}");
    }

    public void resetStats() {
        post("/_admin/stats/reset", "{}");
    }

    public int calls() {
        return get("/_admin/stats").path("total").asInt();
    }

    public JsonNode stats() {
        return get("/_admin/stats");
    }

    public JsonNode writes() {
        return get("/_admin/writes").path("writes");
    }

    public JsonNode record(String kind, String id) {
        return get("/_admin/records/" + kind + "/" + id);
    }

    public void down(boolean down) {
        post("/_admin/mode", "{\"down\": " + down + "}");
    }

    /** Change a record as another user (bumps its version). */
    public JsonNode touch(String kind, String id, String byUserId, String setJson) {
        return post("/_admin/touch", "{\"kind\":\"" + kind + "\",\"id\":\"" + id + "\",\"by\":\"" + byUserId + "\",\"set\":" + setJson + "}");
    }

    public JsonNode get(String path) {
        return send(HttpRequest.newBuilder(URI.create(url + path)).GET());
    }

    public JsonNode post(String path, String body) {
        return send(HttpRequest.newBuilder(URI.create(url + path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    /** An authenticated CRM read, counted like any other. */
    public JsonNode crmGet(String path) {
        return send(HttpRequest.newBuilder(URI.create(url + path)).header("Authorization", "Bearer " + TOKEN).GET());
    }

    private JsonNode send(HttpRequest.Builder req) {
        try {
            HttpResponse<String> res = http.send(req.timeout(Duration.ofSeconds(10)).build(), HttpResponse.BodyHandlers.ofString());
            return json.readTree(res.body());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
