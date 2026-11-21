package com.onboardingdesk.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.onboardingdesk.crm.CrmClient;
import com.onboardingdesk.crm.CrmClient.BatchPart;
import com.onboardingdesk.crm.CrmException;
import com.onboardingdesk.crm.CrmModels.Page;
import com.onboardingdesk.crm.CrmModels.User;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Who is acting. The operator's email comes in X-Operator-Email and must be an active CRM user. Lookups are cached
 * for a minute (the brief allows it), so most writes don't spend a call on them.
 */
public class OperatorService {
    public static final Duration TTL = Duration.ofMinutes(1);

    private final CrmClient crm;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    private record Cached(User user, Instant at) {
    }

    public OperatorService(CrmClient crm, Clock clock) {
        this.crm = crm;
        this.clock = clock;
    }

    public static String normalize(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    /** 403 before any CRM call when there is no email at all. */
    public static String requireHeader(String email) {
        String e = normalize(email);
        if (e.isEmpty()) throw ApiException.unknownOperator("Pick who you are: send X-Operator-Email with an active CRM user's email.");
        return e;
    }

    public Optional<User> cached(String email) {
        Cached c = cache.get(normalize(email));
        if (c == null || c.at().plus(TTL).isBefore(clock.instant())) return Optional.empty();
        return Optional.of(c.user());
    }

    /** The active user with that email, from the cache or one CRM call. */
    public User resolve(String email) {
        String e = requireHeader(email);
        Optional<User> hit = cached(e);
        if (hit.isPresent()) return hit.get();
        return accept(e, crm.users(e));
    }

    /** The same, from a users?email= part of a batch. */
    public User resolve(String email, BatchPart part) {
        if (!part.ok()) throw new CrmException.Unavailable("The CRM couldn't look up the operator (it answered " + part.status() + ").");
        Page<User> page = crm.convert(part.body(), new TypeReference<>() {});
        return accept(normalize(email), page.records() == null ? List.of() : page.records());
    }

    private User accept(String email, List<User> users) {
        User user = users.stream()
                .filter(u -> u.email() != null && normalize(u.email()).equals(email))
                .findFirst().orElse(null);
        if (user == null) throw ApiException.unknownOperator("No CRM user has the email " + email + ".");
        if (!user.active()) throw ApiException.unknownOperator(user.name() + " is not an active CRM user.");
        cache.put(email, new Cached(user, clock.instant()));
        return user;
    }

    /** Every active user, one call. Also warms the cache. */
    public List<User> activeUsers() {
        List<User> active = crm.users(null).stream().filter(User::active).toList();
        Instant now = clock.instant();
        active.forEach(u -> cache.put(normalize(u.email()), new Cached(u, now)));
        return active;
    }
}
