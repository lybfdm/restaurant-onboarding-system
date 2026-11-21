package com.onboardingdesk.checklist;

import com.onboardingdesk.crm.CrmModels.Account;
import com.onboardingdesk.crm.CrmModels.Case;
import com.onboardingdesk.crm.CrmModels.Contact;
import com.onboardingdesk.crm.CrmModels.Deal;
import com.onboardingdesk.crm.CrmModels.LineItem;
import com.onboardingdesk.crm.CrmModels.Task;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Every checklist rule from BRIEF.md section 2, and nothing else. Pure functions of the records read from the CRM and
 * the date in Chicago: no I/O, no clock, no Spring. The API, the complete endpoint and the agent all call this.
 */
public final class ChecklistRules {
    public static final String NOT_STARTED = "Not Started";
    public static final String IN_PROGRESS = "In Progress";
    public static final String COMPLETED = "Completed";
    public static final String CANCELED = "Canceled";

    private ChecklistRules() {
    }

    /** The inputs one checklist needs. */
    public record Inputs(Case kase, Source<Account> account, Source<Deal> deal, Source<List<Task>> tasks, LocalDate today) {
    }

    /** The eight items, in order. */
    public static List<ChecklistItem> evaluate(Inputs in) {
        List<ChecklistItem> items = new ArrayList<>(8);
        items.add(claimed(in.kase()));
        items.add(restaurantLinked(in.account()));
        items.add(ownerContact(in.account()));
        items.add(taxRate(in.deal()));
        items.add(equipmentOrdered(in.tasks()));
        items.add(kickoffHeld(in.tasks(), in.today()));
        items.add(onlineOrdering(in.deal(), in.tasks()));
        items.add(ready(items));
        return items;
    }

    /** One task-backed item; used after a completion to answer with the item as it is now. */
    public static ChecklistItem evaluate(Step step, Inputs in) {
        return switch (step) {
            case EQUIPMENT_ORDERED -> equipmentOrdered(in.tasks());
            case KICKOFF_HELD -> kickoffHeld(in.tasks(), in.today());
            case ONLINE_ORDERING -> onlineOrdering(in.deal(), in.tasks());
            default -> evaluate(in).get(step.ordinal());
        };
    }

    // ------------------------------------------------------------------ 1-4

    static ChecklistItem claimed(Case kase) {
        var owner = kase.owner();
        if (owner == null) return ChecklistItem.of(Step.CLAIMED, Status.TODO, "No owner: nobody has claimed this Case");
        if (owner.isQueue()) return ChecklistItem.of(Step.CLAIMED, Status.TODO, "Unclaimed: waiting in " + owner.name());
        return ChecklistItem.of(Step.CLAIMED, Status.OK, "Claimed by " + owner.name());
    }

    static ChecklistItem restaurantLinked(Source<Account> account) {
        if (account.isUnavailable()) return unknown(Step.RESTAURANT_LINKED, "Couldn't load the restaurant's account");
        Account a = account.value();
        if (a == null) return unknown(Step.RESTAURANT_LINKED, "The Case has no account");
        if (a.restaurantId() == null || a.restaurantId().isBlank()) {
            return ChecklistItem.of(Step.RESTAURANT_LINKED, Status.TODO, "Restaurant not created yet");
        }
        return ChecklistItem.of(Step.RESTAURANT_LINKED, Status.OK, "Linked to restaurant " + a.restaurantId());
    }

    static ChecklistItem ownerContact(Source<Account> account) {
        if (account.isUnavailable()) return unknown(Step.OWNER_CONTACT, "Couldn't load the restaurant's contacts");
        Account a = account.value();
        if (a == null) return unknown(Step.OWNER_CONTACT, "The Case has no account");
        List<Contact> contract = a.contacts() == null ? List.of()
                : a.contacts().stream().filter(c -> c != null && "contract".equals(c.role())).toList();
        if (contract.isEmpty()) return ChecklistItem.of(Step.OWNER_CONTACT, Status.FAIL, "No contract contact");
        boolean withEmail = contract.stream().anyMatch(c -> c.email() != null && !c.email().isBlank());
        if (!withEmail) return ChecklistItem.of(Step.OWNER_CONTACT, Status.WARN, "Contract contact has no email");
        return ChecklistItem.of(Step.OWNER_CONTACT, Status.OK, "Contract contact has an email");
    }

    static ChecklistItem taxRate(Source<Deal> deal) {
        if (deal.isUnavailable()) return unknown(Step.TAX_RATE, "Couldn't load the deal");
        if (!deal.isLoaded() || deal.value() == null) return ChecklistItem.of(Step.TAX_RATE, Status.TODO, "No deal yet");
        Optional<BigDecimal> percent = TaxRate.percent(deal.value().taxRate());
        if (percent.isPresent() && TaxRate.plausible(percent.get())) {
            return ChecklistItem.of(Step.TAX_RATE, Status.OK, "Tax rate " + TaxRate.format(percent.get()));
        }
        // The text itself stays out of the message: it is free text from the deal.
        return ChecklistItem.of(Step.TAX_RATE, Status.WARN, "Tax rate needs review");
    }

    // ------------------------------------------------------------------ 5-7, task-backed

    static ChecklistItem equipmentOrdered(Source<List<Task>> tasks) {
        Step step = Step.EQUIPMENT_ORDERED;
        if (tasks.isUnavailable()) return unknown(step, "Couldn't load the tasks");
        Task t = findTask(step, tasks.value()).orElse(null);
        if (t == null) return ChecklistItem.of(step, Status.TODO, "No \"Order Equipment\" task yet");
        if (COMPLETED.equals(t.status())) return taskItem(step, Status.OK, "Equipment ordered", null, t);
        return taskItem(step, Status.TODO, "Equipment not ordered yet", null, t);
    }

    static ChecklistItem kickoffHeld(Source<List<Task>> tasks, LocalDate today) {
        Step step = Step.KICKOFF_HELD;
        if (tasks.isUnavailable()) return unknown(step, "Couldn't load the tasks");
        Task t = findTask(step, tasks.value()).orElse(null);
        if (t == null) return ChecklistItem.of(step, Status.TODO, "No kickoff meeting task yet");
        if (COMPLETED.equals(t.status())) return taskItem(step, Status.OK, "Kickoff meeting held", null, t);
        LocalDate due = parseDate(t.dueDate());
        if (isOpen(t) && due != null && due.isBefore(today)) {
            int overdue = (int) ChronoUnit.DAYS.between(due, today);
            return taskItem(step, Status.WARN, "Kickoff meeting overdue (was due " + due + ")", overdue, t);
        }
        String msg = due == null ? "Kickoff meeting not held yet" : "Kickoff meeting due " + due;
        return taskItem(step, Status.TODO, msg, null, t);
    }

    static ChecklistItem onlineOrdering(Source<Deal> deal, Source<List<Task>> tasks) {
        Step step = Step.ONLINE_ORDERING;
        if (deal.isUnavailable()) return unknown(step, "Couldn't load the deal");
        if (!deal.isLoaded() || deal.value() == null) return ChecklistItem.of(step, Status.NA, "No deal yet");
        if (!boughtOnlineOrdering(deal.value())) return ChecklistItem.of(step, Status.NA, "Online ordering not purchased");
        if (tasks.isUnavailable()) return unknown(step, "Couldn't load the tasks");
        Task t = findTask(step, tasks.value()).orElse(null);
        if (t == null) return ChecklistItem.of(step, Status.TODO, "No \"Set Up Online Ordering\" task yet");
        if (COMPLETED.equals(t.status())) return taskItem(step, Status.OK, "Online ordering set up", null, t);
        return taskItem(step, Status.TODO, "Online ordering not set up yet", null, t);
    }

    // ------------------------------------------------------------------ 8

    static ChecklistItem ready(List<ChecklistItem> above) {
        long blocking = above.stream().filter(i -> i.status() == Status.TODO || i.status() == Status.WARN || i.status() == Status.FAIL).count();
        if (blocking > 0) {
            return ChecklistItem.of(Step.READY, Status.TODO, blocking + (blocking == 1 ? " item needs" : " items need") + " attention");
        }
        if (above.stream().anyMatch(i -> i.status() == Status.UNKNOWN)) {
            return ChecklistItem.of(Step.READY, Status.UNKNOWN, "Some data couldn't be loaded");
        }
        return ChecklistItem.of(Step.READY, Status.OK, "Ready to go live");
    }

    // ------------------------------------------------------------------ helpers

    /** Among the Case's Tasks whose subject names the step, leave out Canceled ones and take the newest by createdAt. */
    public static Optional<Task> findTask(Step step, List<Task> tasks) {
        if (tasks == null) return Optional.empty();
        return tasks.stream()
                .filter(t -> step.matches(t.subject()))
                .filter(t -> !CANCELED.equals(t.status()))
                .max(Comparator.comparing((Task t) -> parseInstant(t.createdAt()))
                        .thenComparing(t -> t.id() == null ? "" : t.id()));
    }

    public static boolean isOpen(Task t) {
        return NOT_STARTED.equals(t.status()) || IN_PROGRESS.equals(t.status());
    }

    public static boolean boughtOnlineOrdering(Deal deal) {
        if (deal.lineItems() == null) return false;
        return deal.lineItems().stream().map(LineItem::product)
                .anyMatch(p -> p != null && p.startsWith("Online Ordering"));
    }

    private static ChecklistItem taskItem(Step step, Status status, String message, Integer overdueDays, Task t) {
        return new ChecklistItem(step.key(), status, message, overdueDays, isOpen(t), TaskRef.of(t));
    }

    private static ChecklistItem unknown(Step step, String message) {
        return ChecklistItem.of(step, Status.UNKNOWN, message);
    }

    private static Instant parseInstant(String s) {
        try {
            return s == null ? Instant.EPOCH : Instant.parse(s);
        } catch (DateTimeParseException e) {
            return Instant.EPOCH;
        }
    }

    private static LocalDate parseDate(String s) {
        try {
            return s == null || s.isBlank() ? null : LocalDate.parse(s);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
