package com.onboardingdesk.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.onboardingdesk.agent.AgentService;
import com.onboardingdesk.agent.AgentService.HistoryEntry;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The agent's own endpoints (not part of openapi.yaml; described in DESIGN.md). */
@RestController
@RequestMapping("/api/agent")
public class AgentController {
    private final AgentService agent;

    public AgentController(AgentService agent) {
        this.agent = agent;
    }

    @GetMapping("/status")
    public AgentService.Status status() {
        return agent.status();
    }

    /** {"message": "...", "history": [{"role": "user"|"assistant", "text": "..."}]} */
    @PostMapping("/messages")
    public AgentService.Reply message(@RequestHeader(value = ApiController.OPERATOR, required = false) String operator,
                                      @RequestBody(required = false) JsonNode body) {
        String message = body == null ? null : body.path("message").asText(null);
        List<HistoryEntry> history = new ArrayList<>();
        if (body != null) {
            for (JsonNode h : body.path("history")) {
                history.add(new HistoryEntry(h.path("role").asText("user"), h.path("text").asText("")));
            }
        }
        return agent.ask(operator, message, history);
    }

    @PostMapping("/proposals/{id}/confirm")
    public AgentService.ConfirmResult confirm(@PathVariable("id") String id,
                                              @RequestHeader(value = ApiController.OPERATOR, required = false) String operator) {
        return agent.confirm(id, operator);
    }

    @PostMapping("/proposals/{id}/cancel")
    public Map<String, Object> cancel(@PathVariable("id") String id,
                                      @RequestHeader(value = ApiController.OPERATOR, required = false) String operator) {
        agent.cancel(id, operator);
        return Map.of("canceled", true);
    }
}
