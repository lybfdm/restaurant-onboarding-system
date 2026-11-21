package com.onboardingdesk.agent;

import com.onboardingdesk.service.ApiException;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Pending proposals. One use each; they expire after 15 minutes; only the person they were made for can use them. */
public class ProposalStore {
    public static final Duration TTL = Duration.ofMinutes(15);

    private final Clock clock;
    private final Map<String, Proposal> pending = new ConcurrentHashMap<>();

    public ProposalStore(Clock clock) {
        this.clock = clock;
    }

    public Proposal add(String operatorEmail, String action, String caseId, String caseNumber, String restaurantName,
                        String stepKey, int version, String summary) {
        pending.values().removeIf(p -> p.createdAt().plus(TTL).isBefore(clock.instant()));
        Proposal p = new Proposal("prp_" + UUID.randomUUID(), operatorEmail, action, caseId, caseNumber, restaurantName,
                stepKey, version, summary, clock.instant());
        pending.put(p.id(), p);
        return p;
    }

    /** Removes and returns the proposal, or answers 404 / 403. */
    public Proposal take(String id, String operatorEmail) {
        Proposal p = pending.get(id == null ? "" : id);
        if (p == null || p.createdAt().plus(TTL).isBefore(clock.instant())) {
            if (p != null) pending.remove(id);
            throw ApiException.notFound("That proposal has expired or was already used. Ask the agent again.");
        }
        if (!p.operatorEmail().equals(operatorEmail)) {
            throw ApiException.unknownOperator("That proposal was made for someone else.");
        }
        pending.remove(id);
        return p;
    }

    public int size() {
        return pending.size();
    }
}
