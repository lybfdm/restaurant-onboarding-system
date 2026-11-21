package com.onboardingdesk.agent;

import java.time.Instant;

/**
 * A write the agent proposed and the person has not confirmed yet. Held on the server: the browser only ever sends
 * back its id, so neither the model nor the browser can change what gets written, or the version it is checked against.
 */
public record Proposal(
        String id,
        String operatorEmail,
        String action,       // "claim" or "complete"
        String caseId,
        String caseNumber,
        String restaurantName,
        String stepKey,      // for "complete"
        int version,         // the Case version (claim) or Task version (complete) the proposal was made from
        String summary,
        Instant createdAt) {
}
