package com.onboardingdesk.service;

import java.util.LinkedHashMap;
import java.util.Map;

/** An answer the API gives on purpose: an HTTP status, an error code from openapi.yaml, a sentence, and extra fields. */
public class ApiException extends RuntimeException {
    private final int status;
    private final String code;
    private final Map<String, Object> extra;

    public ApiException(int status, String code, String message) {
        this(status, code, message, Map.of());
    }

    public ApiException(int status, String code, String message, Map<String, Object> extra) {
        super(message);
        this.status = status;
        this.code = code;
        this.extra = new LinkedHashMap<>(extra);
    }

    public int status() {
        return status;
    }

    public String code() {
        return code;
    }

    public Map<String, Object> extra() {
        return extra;
    }

    /** The JSON body: {"error", "message", ...extra}. */
    public Map<String, Object> body() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", code);
        body.put("message", getMessage());
        body.putAll(extra);
        return body;
    }

    public static ApiException badRequest(String message) {
        return new ApiException(400, "bad_request", message);
    }

    public static ApiException notFound(String message) {
        return new ApiException(404, "not_found", message);
    }

    public static ApiException unknownOperator(String message) {
        return new ApiException(403, "unknown_operator", message);
    }

    public static ApiException crmUnavailable(String message) {
        return new ApiException(503, "crm_unavailable", message);
    }

    public static ApiException conflict(String what, String changedBy, String changedAt) {
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("changedBy", changedBy == null ? "someone" : changedBy);
        extra.put("changedAt", changedAt);
        String when = changedAt == null ? "" : " at " + changedAt;
        return new ApiException(409, "conflict", what + " was changed by " + extra.get("changedBy") + when
                + " since you loaded it. Reload to see the change.", extra);
    }
}
