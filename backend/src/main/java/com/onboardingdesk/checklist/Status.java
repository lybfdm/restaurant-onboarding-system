package com.onboardingdesk.checklist;

import com.fasterxml.jackson.annotation.JsonValue;

public enum Status {
    OK("OK"), TODO("TODO"), WARN("WARN"), FAIL("FAIL"), UNKNOWN("UNKNOWN"), NA("N/A");

    private final String wire;

    Status(String wire) {
        this.wire = wire;
    }

    @JsonValue
    public String wire() {
        return wire;
    }
}
