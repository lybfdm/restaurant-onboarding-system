package com.onboardingdesk.checklist;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** The eight checklist items, in the order BRIEF.md lists them. Steps 5 to 7 are backed by a Task. */
public enum Step {
    CLAIMED("claimed"),
    RESTAURANT_LINKED("restaurant_linked"),
    OWNER_CONTACT("owner_contact"),
    TAX_RATE("tax_rate"),
    EQUIPMENT_ORDERED("equipment_ordered", "Order Equipment", "Order Equipment - 3PL"),
    KICKOFF_HELD("kickoff_held", "Conduct Kickoff Meeting"),
    ONLINE_ORDERING("online_ordering", "Set Up Online Ordering"),
    READY("ready");

    private final String key;
    private final List<String> subjects;

    Step(String key, String... subjects) {
        this.key = key;
        this.subjects = List.of(subjects);
    }

    public String key() {
        return key;
    }

    /** The Task subjects that back this step; empty when no Task backs it. */
    public List<String> subjects() {
        return subjects;
    }

    public boolean taskBacked() {
        return !subjects.isEmpty();
    }

    /** True when the subject a person typed names this step: case and surrounding spaces don't matter. */
    public boolean matches(String subject) {
        if (subject == null) return false;
        String s = subject.strip().toLowerCase(Locale.ROOT);
        return subjects.stream().anyMatch(x -> x.toLowerCase(Locale.ROOT).equals(s));
    }

    public static Optional<Step> byKey(String key) {
        for (Step s : values()) {
            if (s.key.equals(key)) return Optional.of(s);
        }
        return Optional.empty();
    }
}
