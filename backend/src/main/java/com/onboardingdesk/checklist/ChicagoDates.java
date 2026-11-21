package com.onboardingdesk.checklist;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;

/** The team works in Chicago: "today" and "age in days" are calendar dates there, whatever the server's zone. */
public final class ChicagoDates {
    public static final ZoneId ZONE = ZoneId.of("America/Chicago");

    private ChicagoDates() {
    }

    public static LocalDate today(Clock clock) {
        return LocalDate.ofInstant(clock.instant(), ZONE);
    }

    public static LocalDate dateOf(String isoInstant) {
        return LocalDate.ofInstant(Instant.parse(isoInstant), ZONE);
    }

    /** Calendar days in Chicago from the day the instant fell on to today; never negative. */
    public static int ageDays(String createdAt, LocalDate today) {
        if (createdAt == null) return 0;
        long days = ChronoUnit.DAYS.between(dateOf(createdAt), today);
        return (int) Math.max(0, days);
    }
}
