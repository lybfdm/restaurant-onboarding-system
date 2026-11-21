package com.onboardingdesk.checklist;

import com.onboardingdesk.config.AppConfig;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChicagoDatesTest {

    @Test
    void todayIsTheCalendarDateInChicagoNotUtc() {
        // 03:00 UTC on Nov 10 is 21:00 on Nov 9 in Chicago.
        assertEquals(LocalDate.parse("2026-11-09"), ChicagoDates.today(AppConfig.clockFrom("2026-11-10T03:00:00Z")));
        assertEquals(LocalDate.parse("2026-11-10"), ChicagoDates.today(AppConfig.clockFrom("2026-11-10T06:00:00Z")));
    }

    @Test
    void ageCountsChicagoCalendarDays() {
        LocalDate today = LocalDate.parse("2026-11-09");
        assertEquals(0, ChicagoDates.ageDays("2026-11-10T02:00:00Z", today)); // 20:00 Nov 9 in Chicago
        assertEquals(1, ChicagoDates.ageDays("2026-11-09T05:00:00Z", today)); // 23:00 Nov 8 in Chicago
        assertEquals(2, ChicagoDates.ageDays("2026-11-07T23:59:00Z", today)); // 17:59 Nov 7
        assertEquals(0, ChicagoDates.ageDays("2026-11-12T00:00:00Z", today)); // future: never negative
    }

    @Test
    void ageAcrossTheDaylightSavingChange() {
        // DST ended Nov 1 2026 in Chicago; calendar days still count one per date.
        assertEquals(10, ChicagoDates.ageDays("2026-10-30T15:00:00Z", LocalDate.parse("2026-11-09")));
    }
}
