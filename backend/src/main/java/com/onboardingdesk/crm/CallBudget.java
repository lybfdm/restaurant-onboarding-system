package com.onboardingdesk.crm;

/**
 * Counts the CRM calls one request makes, and optionally caps them. The CRM client charges the budget of the current
 * thread before every call, so a cap holds whatever the code above it (or a model driving it) does.
 *
 * <pre>
 * try (CallBudget budget = CallBudget.open(10)) { ... budget.used() ... }
 * </pre>
 */
public final class CallBudget implements AutoCloseable {
    private static final ThreadLocal<CallBudget> CURRENT = new ThreadLocal<>();

    private final int limit;
    private final CallBudget outer;
    private int used;

    private CallBudget(int limit, CallBudget outer) {
        this.limit = limit;
        this.outer = outer;
    }

    /** Opens a budget for this thread. Nested budgets each count, and each enforces its own limit. */
    public static CallBudget open(int limit) {
        CallBudget budget = new CallBudget(limit, CURRENT.get());
        CURRENT.set(budget);
        return budget;
    }

    /** Opens a budget that only counts. */
    public static CallBudget counting() {
        return open(Integer.MAX_VALUE);
    }

    /** Called by the CRM client before each call. */
    static void charge() {
        for (CallBudget b = CURRENT.get(); b != null; b = b.outer) {
            if (b.used >= b.limit) {
                throw new CrmException.BudgetExceeded(b.limit);
            }
        }
        for (CallBudget b = CURRENT.get(); b != null; b = b.outer) {
            b.used++;
        }
    }

    public int used() {
        return used;
    }

    public int limit() {
        return limit;
    }

    public int remaining() {
        return limit == Integer.MAX_VALUE ? Integer.MAX_VALUE : limit - used;
    }

    @Override
    public void close() {
        if (CURRENT.get() == this) {
            if (outer == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(outer);
            }
        }
    }
}
