package com.onboardingdesk.service;

import com.onboardingdesk.service.Dtos.ActivityRow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * The app's own record of every write it attempted: the CRM records every API write as "Integration User", so this is
 * the only place that knows which person did what. Kept in memory (the brief allows it); it is lost on restart.
 */
public class ActivityLog {
    private static final Logger log = LoggerFactory.getLogger(ActivityLog.class);

    private final Clock clock;
    private final List<ActivityRow> rows = new ArrayList<>();
    private final AtomicLong seq = new AtomicLong();

    public ActivityLog(Clock clock) {
        this.clock = clock;
    }

    public ActivityRow success(String operator, String action, String caseId, Map<String, Object> before, Map<String, Object> after) {
        return add(operator, action, caseId, before, after, "success", null);
    }

    public ActivityRow failure(String operator, String action, String caseId, Map<String, Object> before, String error) {
        return add(operator, action, caseId, before, null, "failed", error);
    }

    private synchronized ActivityRow add(String operator, String action, String caseId, Map<String, Object> before,
                                         Map<String, Object> after, String result, String error) {
        ActivityRow row = new ActivityRow("act_" + seq.incrementAndGet(), clock.instant().toString(), operator, action,
                caseId, before, after, result, error);
        rows.add(row);
        log.info("activity {} action={} case={} result={}{}", row.id(), action, caseId, result, error == null ? "" : " error=" + error);
        return row;
    }

    public record PageOf(List<ActivityRow> rows, int total) {
    }

    /** Newest first; page counts from 1. */
    public synchronized PageOf list(String caseId, int page, int size) {
        List<ActivityRow> matching = new ArrayList<>();
        for (int i = rows.size() - 1; i >= 0; i--) {
            ActivityRow r = rows.get(i);
            if (caseId == null || caseId.equals(r.caseId())) matching.add(r);
        }
        int from = Math.min(matching.size(), (page - 1) * size);
        int to = Math.min(matching.size(), from + size);
        return new PageOf(List.copyOf(matching.subList(from, to)), matching.size());
    }
}
