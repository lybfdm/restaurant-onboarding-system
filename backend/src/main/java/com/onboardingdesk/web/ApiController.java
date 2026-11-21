package com.onboardingdesk.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.onboardingdesk.checklist.ChecklistItem;
import com.onboardingdesk.service.ActivityLog;
import com.onboardingdesk.service.ApiException;
import com.onboardingdesk.service.CaseService;
import com.onboardingdesk.service.Dtos;
import com.onboardingdesk.service.OperatorService;
import com.onboardingdesk.service.WriteService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** The contract in openapi.yaml. Thin: parse, call a service, shape the answer. Errors go to ApiExceptionHandler. */
@RestController
@RequestMapping("/api")
public class ApiController {
    static final String OPERATOR = "X-Operator-Email";

    private final OperatorService operators;
    private final CaseService cases;
    private final WriteService writes;
    private final ActivityLog activity;

    public ApiController(OperatorService operators, CaseService cases, WriteService writes, ActivityLog activity) {
        this.operators = operators;
        this.cases = cases;
        this.writes = writes;
        this.activity = activity;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of("status", "ok");
    }

    @GetMapping("/users")
    public Map<String, Object> users() {
        List<Dtos.User> users = operators.activeUsers().stream().map(Dtos.User::of).toList();
        return Map.of("users", users);
    }

    @GetMapping("/cases")
    public Map<String, Object> cases(@RequestParam(value = "scope", required = false) String scope,
                                     @RequestHeader(value = OPERATOR, required = false) String operator) {
        return Map.of("cases", cases.listOpen(scope, operator));
    }

    @GetMapping("/cases/{id}")
    public Dtos.CaseDetail caseDetail(@PathVariable("id") String id) {
        return cases.detail(id);
    }

    @PostMapping("/cases/{id}/claim")
    public Map<String, Object> claim(@PathVariable("id") String id,
                                     @RequestHeader(value = OPERATOR, required = false) String operator,
                                     @RequestBody(required = false) JsonNode body) {
        return Map.of("case", writes.claim(id, operator, version(body)));
    }

    @PostMapping("/cases/{id}/steps/{key}/complete")
    public Map<String, Object> complete(@PathVariable("id") String id, @PathVariable("key") String key,
                                        @RequestHeader(value = OPERATOR, required = false) String operator,
                                        @RequestBody(required = false) JsonNode body) {
        ChecklistItem item = writes.complete(id, key, operator, version(body));
        return Map.of("item", item);
    }

    @GetMapping("/activity")
    public Map<String, Object> activity(@RequestParam(value = "caseId", required = false) String caseId,
                                        @RequestParam(value = "page", required = false) String page,
                                        @RequestParam(value = "size", required = false) String size) {
        int p = intParam("page", page, 1, 1, Integer.MAX_VALUE);
        int s = intParam("size", size, 50, 1, 100);
        ActivityLog.PageOf result = activity.list(caseId == null || caseId.isBlank() ? null : caseId, p, s);
        return Map.of("rows", result.rows(), "total", result.total());
    }

    /** The version from {"version": n}; null when missing or not a whole number (the service answers 400). */
    static Integer version(JsonNode body) {
        if (body == null || !body.isObject()) return null;
        JsonNode v = body.get("version");
        if (v == null || !v.isIntegralNumber() || !v.canConvertToInt()) return null;
        return v.intValue();
    }

    static int intParam(String name, String value, int dflt, int min, int max) {
        if (value == null || value.isBlank()) return dflt;
        try {
            int n = Integer.parseInt(value.strip());
            if (n < min || n > max) throw new NumberFormatException();
            return n;
        } catch (NumberFormatException e) {
            throw ApiException.badRequest(name + " must be a whole number from " + min + (max == Integer.MAX_VALUE ? " up" : " to " + max) + ".");
        }
    }
}
