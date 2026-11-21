package com.onboardingdesk.agent;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;

/**
 * The model, behind an interface so tests can put a scripted stand-in in its place. The shapes follow tool-use chat
 * APIs: the model answers with text and/or tool calls; we answer tool calls with tool results.
 */
public interface LlmClient {

    /** False when no key is configured: the agent then says it is unavailable and the rest of the app works. */
    boolean available();

    String model();

    Response complete(String system, List<Message> messages, List<ToolSpec> tools);

    record ToolSpec(String name, String description, JsonNode inputSchema) {
    }

    record Message(String role, List<Block> content) {
        public static Message user(String text) {
            return new Message("user", List.of(new Text(text)));
        }

        public static Message assistant(String text) {
            return new Message("assistant", List.of(new Text(text)));
        }
    }

    sealed interface Block permits Text, ToolUse, ToolResult {
    }

    record Text(String text) implements Block {
    }

    record ToolUse(String id, String name, JsonNode input) implements Block {
    }

    record ToolResult(String toolUseId, String content, boolean isError) implements Block {
    }

    record Response(List<Block> content) {
        public List<ToolUse> toolUses() {
            return content.stream().filter(b -> b instanceof ToolUse).map(b -> (ToolUse) b).toList();
        }

        public String text() {
            StringBuilder sb = new StringBuilder();
            for (Block b : content) {
                if (b instanceof Text t && t.text() != null) {
                    if (!sb.isEmpty()) sb.append("\n");
                    sb.append(t.text());
                }
            }
            return sb.toString().strip();
        }
    }

    /** The model could not be reached or answered with an error. */
    class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message);
        }

        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Used when no key is configured. */
    LlmClient NONE = new LlmClient() {
        @Override
        public boolean available() {
            return false;
        }

        @Override
        public String model() {
            return null;
        }

        @Override
        public Response complete(String system, List<Message> messages, List<ToolSpec> tools) {
            throw new Unavailable("No model is configured.");
        }
    };
}
