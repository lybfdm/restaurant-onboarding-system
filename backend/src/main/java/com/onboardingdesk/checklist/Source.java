package com.onboardingdesk.checklist;

/**
 * One input of the checklist (the Account, the Deal or the Tasks) as it was read: loaded, absent (a Case with no Deal)
 * or unavailable (the read failed). Unavailable is never treated as "no data".
 */
public record Source<T>(State state, T value) {
    public enum State { LOADED, ABSENT, UNAVAILABLE }

    public static <T> Source<T> loaded(T value) {
        return new Source<>(State.LOADED, value);
    }

    public static <T> Source<T> absent() {
        return new Source<>(State.ABSENT, null);
    }

    public static <T> Source<T> unavailable() {
        return new Source<>(State.UNAVAILABLE, null);
    }

    public boolean isLoaded() {
        return state == State.LOADED;
    }

    public boolean isUnavailable() {
        return state == State.UNAVAILABLE;
    }
}
