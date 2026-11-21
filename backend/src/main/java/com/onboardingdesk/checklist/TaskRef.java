package com.onboardingdesk.checklist;

import com.onboardingdesk.crm.CrmModels.Task;

public record TaskRef(String id, int version, String status) {
    public static TaskRef of(Task t) {
        return t == null ? null : new TaskRef(t.id(), t.version(), t.status());
    }
}
