package com.onboardingdesk.checklist;

import com.fasterxml.jackson.annotation.JsonInclude;

/** One line of the checklist, exactly as openapi.yaml names it. overdueDays is only present on a WARN kickoff. */
public record ChecklistItem(
        String key,
        Status status,
        String message,
        @JsonInclude(JsonInclude.Include.NON_NULL) Integer overdueDays,
        boolean completable,
        TaskRef task) {

    public static ChecklistItem of(Step step, Status status, String message) {
        return new ChecklistItem(step.key(), status, message, null, false, null);
    }
}
