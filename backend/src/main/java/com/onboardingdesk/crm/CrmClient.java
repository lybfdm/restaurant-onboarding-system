package com.onboardingdesk.crm;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onboardingdesk.crm.CrmModels.Case;
import com.onboardingdesk.crm.CrmModels.Deal;
import com.onboardingdesk.crm.CrmModels.Page;
import com.onboardingdesk.crm.CrmModels.Task;
import com.onboardingdesk.crm.CrmModels.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The only class that talks to Pipeline CRM. Every call goes through {@link #send}, which charges the current
 * {@link CallBudget} and turns CRM answers into {@link CrmException}s. Logs carry method, path and status only.
 */
public class CrmClient {
    private static final Logger log = LoggerFactory.getLogger(CrmClient.class);

    public static final int BATCH_MAX = 10;
    public static final int COUNT_IDS_MAX = 100;

    private final String baseUrl;
    private final String token;
    private final HttpClient http;
    private final ObjectMapper json;
    private final Duration timeout;

    public CrmClient(String baseUrl, String token, Duration timeout) {
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        this.token = token;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(3))
                .build();
        this.json = new ObjectMapper().configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
    }

    // ---------------------------------------------------------------- reads

    public Page<Case> listCases(String status, String ownerId, String cursor) {
        StringBuilder path = new StringBuilder("/v1/cases?status=").append(enc(status));
        if (ownerId != null) path.append("&ownerId=").append(enc(ownerId));
        if (cursor != null) path.append("&cursor=").append(enc(cursor));
        return read(get(path.toString()), new TypeReference<>() {});
    }

    public Case getCase(String id) {
        return read(get(casePath(id)), Case.class);
    }

    public Page<Task> listTasks(String caseId, String cursor) {
        String path = tasksPath(caseId) + (cursor == null ? "" : "?cursor=" + enc(cursor));
        return read(get(path), new TypeReference<>() {});
    }

    public Deal getDeal(String id) {
        return read(get("/v1/deals/" + enc(id)), Deal.class);
    }

    public List<User> users(String email) {
        String path = "/v1/users" + (email == null ? "" : "?email=" + enc(email));
        Page<User> page = read(get(path), new TypeReference<>() {});
        return page.records() == null ? List.of() : page.records();
    }

    /**
     * Open task counts for many Cases. Packs up to 10 task-count reads of 100 ids each into one batch call, so 1000
     * Cases cost one call. Any part that fails makes the whole answer unavailable: a list with wrong counts would lie.
     */
    public Map<String, Integer> openTaskCounts(List<String> caseIds) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        List<List<String>> chunks = new ArrayList<>();
        for (int i = 0; i < caseIds.size(); i += COUNT_IDS_MAX) {
            chunks.add(caseIds.subList(i, Math.min(caseIds.size(), i + COUNT_IDS_MAX)));
        }
        for (int i = 0; i < chunks.size(); i += BATCH_MAX) {
            List<BatchRequest> requests = new ArrayList<>();
            for (int j = i; j < Math.min(chunks.size(), i + BATCH_MAX); j++) {
                requests.add(new BatchRequest("counts" + j, "/v1/task-counts?caseIds=" + enc(String.join(",", chunks.get(j)))));
            }
            for (BatchPart part : batch(requests).values()) {
                if (!part.ok()) {
                    throw new CrmException.Unavailable("Open task counts could not be read (CRM answered " + part.status() + ").");
                }
                part.body().path("counts").fields().forEachRemaining(e -> counts.put(e.getKey(), e.getValue().asInt()));
            }
        }
        return counts;
    }

    public record BatchRequest(String id, String path) {
    }

    public record BatchPart(String id, int status, JsonNode body) {
        public boolean ok() {
            return status == 200;
        }
    }

    /** Up to 10 GETs in one call. The call as a whole may fail; each part may fail on its own too. */
    public Map<String, BatchPart> batch(List<BatchRequest> requests) {
        if (requests.isEmpty() || requests.size() > BATCH_MAX) {
            throw new IllegalArgumentException("A batch holds 1 to " + BATCH_MAX + " requests.");
        }
        ObjectNode body = json.createObjectNode();
        ArrayNode list = body.putArray("requests");
        for (BatchRequest r : requests) {
            list.addObject().put("id", r.id()).put("method", "GET").put("path", r.path());
        }
        JsonNode answer = send("POST", "/v1/batch", body, null, null);
        Map<String, BatchPart> parts = new LinkedHashMap<>();
        for (JsonNode p : answer.path("responses")) {
            parts.put(p.path("id").asText(), new BatchPart(p.path("id").asText(), p.path("status").asInt(), p.path("body")));
        }
        return parts;
    }

    public <T> T convert(JsonNode node, Class<T> type) {
        return json.convertValue(node, type);
    }

    public <T> T convert(JsonNode node, TypeReference<T> type) {
        return json.convertValue(node, type);
    }

    public static String casePath(String id) {
        return "/v1/cases/" + enc(id);
    }

    public static String tasksPath(String caseId) {
        return "/v1/cases/" + enc(caseId) + "/tasks";
    }

    public static String accountPath(String id) {
        return "/v1/accounts/" + enc(id);
    }

    public static String dealPath(String id) {
        return "/v1/deals/" + enc(id);
    }

    public static String userByEmailPath(String email) {
        return "/v1/users?email=" + enc(email);
    }

    // ---------------------------------------------------------------- writes

    public Case patchCaseOwner(String caseId, String ownerId, int version, String idempotencyKey) {
        ObjectNode body = json.createObjectNode().put("ownerId", ownerId);
        return read(send("PATCH", casePath(caseId), body, version, idempotencyKey), Case.class);
    }

    public Task patchTaskStatus(String taskId, String status, int version, String idempotencyKey) {
        ObjectNode body = json.createObjectNode().put("status", status);
        return read(send("PATCH", "/v1/tasks/" + enc(taskId), body, version, idempotencyKey), Task.class);
    }

    // ---------------------------------------------------------------- transport

    private JsonNode get(String path) {
        return send("GET", path, null, null, null);
    }

    private JsonNode send(String method, String path, JsonNode body, Integer ifMatch, String idempotencyKey) {
        CallBudget.charge();
        boolean write = "PATCH".equals(method);
        HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .header("Authorization", "Bearer " + token)
                .header("Accept", "application/json");
        if (body != null) {
            req.header("Content-Type", "application/json")
                    .method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
        } else {
            req.method(method, HttpRequest.BodyPublishers.noBody());
        }
        if (ifMatch != null) req.header("If-Match", String.valueOf(ifMatch));
        if (idempotencyKey != null) req.header("Idempotency-Key", idempotencyKey);

        String route = method + " " + stripQuery(path);
        HttpResponse<String> res;
        long started = System.nanoTime();
        try {
            res = http.send(req.build(), HttpResponse.BodyHandlers.ofString());
        } catch (HttpTimeoutException e) {
            log.warn("crm {} timed out", route);
            if (write) throw new CrmException.WriteTimeout("The CRM did not answer in time; the change may or may not have been applied.");
            throw new CrmException.Unavailable("The CRM did not answer in time.", e);
        } catch (IOException e) {
            log.warn("crm {} failed: {}", route, e.getClass().getSimpleName());
            // A connection that broke mid-write may have delivered the write.
            if (write && !(e instanceof java.net.ConnectException)) {
                throw new CrmException.WriteTimeout("The connection to the CRM broke; the change may or may not have been applied.");
            }
            throw new CrmException.Unavailable("The CRM can't be reached.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CrmException.Unavailable("Interrupted while calling the CRM.", e);
        }
        int status = res.statusCode();
        log.info("crm {} -> {} in {} ms ({})", route, status, (System.nanoTime() - started) / 1_000_000,
                res.headers().firstValue("X-Api-Usage").orElse("usage n/a"));

        JsonNode answer = parse(res.body());
        if (status >= 200 && status < 300) return answer;
        switch (status) {
            case 404 -> throw new CrmException.NotFound("Not found in the CRM: " + stripQuery(path));
            case 412 -> throw new CrmException.VersionMismatch(
                    answer.path("lastModifiedBy").path("name").asText("someone"),
                    answer.path("lastModifiedAt").asText(null),
                    answer.hasNonNull("currentVersion") ? answer.get("currentVersion").asInt() : null);
            case 504 -> {
                if (write) throw new CrmException.WriteTimeout("The CRM timed out; the change may or may not have been applied.");
                throw new CrmException.Unavailable("The CRM timed out.");
            }
            case 401, 403 -> throw new CrmException.Unavailable("The CRM rejected this app's credentials.");
            case 429 -> throw new CrmException.Unavailable("The CRM's daily call allowance is spent; try again tomorrow.");
            case 400, 422, 428 -> throw new CrmException.Rejected("The CRM rejected a request (" + status + " "
                    + answer.path("error").asText("") + ").");
            default -> throw new CrmException.Unavailable("The CRM is unavailable (it answered " + status + ").");
        }
    }

    private JsonNode parse(String text) {
        if (text == null || text.isBlank()) return json.createObjectNode();
        try {
            return json.readTree(text);
        } catch (IOException e) {
            return json.createObjectNode();
        }
    }

    private <T> T read(JsonNode node, Class<T> type) {
        try {
            return json.convertValue(node, type);
        } catch (IllegalArgumentException e) {
            throw new CrmException.Unavailable("The CRM sent an answer this app can't read.", e);
        }
    }

    private <T> T read(JsonNode node, TypeReference<T> type) {
        try {
            return json.convertValue(node, type);
        } catch (IllegalArgumentException e) {
            throw new CrmException.Unavailable("The CRM sent an answer this app can't read.", e);
        }
    }

    private static String stripQuery(String path) {
        int q = path.indexOf('?');
        return q < 0 ? path : path.substring(0, q);
    }

    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
