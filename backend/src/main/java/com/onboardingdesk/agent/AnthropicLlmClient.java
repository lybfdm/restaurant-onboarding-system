package com.onboardingdesk.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** Anthropic's Messages API over plain HTTP (no SDK). Logs status and timing only, never prompts or the key. */
public class AnthropicLlmClient implements LlmClient {
    private static final Logger log = LoggerFactory.getLogger(AnthropicLlmClient.class);

    private final String apiKey;
    private final String model;
    private final URI endpoint;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final ObjectMapper json = new ObjectMapper();

    public AnthropicLlmClient(String apiKey, String model, String baseUrl) {
        this.apiKey = apiKey;
        this.model = model;
        this.endpoint = URI.create((baseUrl == null || baseUrl.isBlank() ? "https://api.anthropic.com" : baseUrl.replaceAll("/$", "")) + "/v1/messages");
    }

    @Override
    public boolean available() {
        return apiKey != null && !apiKey.isBlank();
    }

    @Override
    public String model() {
        return model;
    }

    @Override
    public Response complete(String system, List<Message> messages, List<ToolSpec> tools) {
        ObjectNode body = json.createObjectNode();
        body.put("model", model);
        body.put("max_tokens", 1024);
        body.put("system", system);
        ArrayNode toolList = body.putArray("tools");
        for (ToolSpec t : tools) {
            toolList.addObject().put("name", t.name()).put("description", t.description()).set("input_schema", t.inputSchema());
        }
        ArrayNode list = body.putArray("messages");
        for (Message m : messages) {
            ObjectNode msg = list.addObject().put("role", m.role());
            ArrayNode content = msg.putArray("content");
            for (Block b : m.content()) {
                switch (b) {
                    case Text t -> content.addObject().put("type", "text").put("text", t.text());
                    case ToolUse u -> content.addObject().put("type", "tool_use").put("id", u.id()).put("name", u.name()).set("input", u.input());
                    case ToolResult r -> content.addObject().put("type", "tool_result").put("tool_use_id", r.toolUseId())
                            .put("content", r.content()).put("is_error", r.isError());
                }
            }
        }

        HttpRequest req = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(60))
                .header("x-api-key", apiKey)
                .header("anthropic-version", "2023-06-01")
                .header("content-type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
                .build();
        long started = System.nanoTime();
        HttpResponse<String> res;
        try {
            res = http.send(req, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new Unavailable("The model can't be reached.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable("Interrupted while calling the model.", e);
        }
        log.info("model {} -> {} in {} ms", model, res.statusCode(), (System.nanoTime() - started) / 1_000_000);
        if (res.statusCode() != 200) throw new Unavailable("The model answered " + res.statusCode() + ".");

        try {
            JsonNode answer = json.readTree(res.body());
            List<Block> blocks = new ArrayList<>();
            for (JsonNode b : answer.path("content")) {
                switch (b.path("type").asText()) {
                    case "text" -> blocks.add(new Text(b.path("text").asText()));
                    case "tool_use" -> blocks.add(new ToolUse(b.path("id").asText(), b.path("name").asText(), b.path("input")));
                    default -> { }
                }
            }
            return new Response(blocks);
        } catch (IOException e) {
            throw new Unavailable("The model sent an answer this app can't read.", e);
        }
    }
}
