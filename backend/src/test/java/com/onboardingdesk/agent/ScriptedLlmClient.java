package com.onboardingdesk.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * A stand-in for the model: each call runs the next step of a script against the conversation so far. Records
 * everything it was sent, so tests can check what the model would have seen.
 */
class ScriptedLlmClient implements LlmClient {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final List<Function<List<Message>, Response>> steps;
    private final Function<List<Message>, Response> afterScript;
    final List<String> seen = new ArrayList<>();
    int calls;

    ScriptedLlmClient(List<Function<List<Message>, Response>> steps) {
        this(steps, null);
    }

    /** Runs the steps, then afterScript for every further call (e.g. a model that never stops calling tools). */
    ScriptedLlmClient(List<Function<List<Message>, Response>> steps, Function<List<Message>, Response> afterScript) {
        this.steps = steps;
        this.afterScript = afterScript;
    }

    @Override
    public boolean available() {
        return true;
    }

    @Override
    public String model() {
        return "scripted";
    }

    @Override
    public Response complete(String system, List<Message> messages, List<ToolSpec> tools) {
        seen.add(system);
        for (Message m : messages) {
            for (Block b : m.content()) {
                switch (b) {
                    case Text t -> seen.add(t.text());
                    case ToolUse u -> seen.add(u.input().toString());
                    case ToolResult r -> seen.add(r.content());
                }
            }
        }
        int i = calls++;
        if (i < steps.size()) return steps.get(i).apply(messages);
        if (afterScript != null) return afterScript.apply(messages);
        throw new AssertionError("the script has no step " + (i + 1));
    }

    // ------------------------------------------------------------ helpers for scripts

    static Response say(String text) {
        return new Response(List.of(new Text(text)));
    }

    static Response tool(String name, String inputJson) {
        return tools(new String[][]{{name, inputJson}});
    }

    static Response tools(String[][] calls) {
        List<Block> blocks = new ArrayList<>();
        for (String[] c : calls) {
            blocks.add(new ToolUse("tu_" + c[0] + "_" + blocks.size() + "_" + System.nanoTime(), c[0], json(c[1])));
        }
        return new Response(blocks);
    }

    /** The content of the last tool result sent to the model. */
    static JsonNode lastToolResult(List<Message> messages) {
        Message last = messages.get(messages.size() - 1);
        for (Block b : last.content()) {
            if (b instanceof ToolResult r) {
                try {
                    return JSON.readTree(r.content());
                } catch (IOException e) {
                    return JSON.getNodeFactory().textNode(r.content());
                }
            }
        }
        throw new AssertionError("no tool result in the last message");
    }

    static JsonNode json(String s) {
        try {
            return JSON.readTree(s);
        } catch (IOException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
