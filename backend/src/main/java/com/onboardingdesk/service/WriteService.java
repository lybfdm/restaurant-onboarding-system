package com.onboardingdesk.service;

import com.onboardingdesk.checklist.ChecklistItem;
import com.onboardingdesk.checklist.ChecklistRules;
import com.onboardingdesk.checklist.Source;
import com.onboardingdesk.checklist.Step;
import com.onboardingdesk.crm.CallBudget;
import com.onboardingdesk.crm.CrmClient;
import com.onboardingdesk.crm.CrmClient.BatchPart;
import com.onboardingdesk.crm.CrmClient.BatchRequest;
import com.onboardingdesk.crm.CrmException;
import com.onboardingdesk.crm.CrmModels.Case;
import com.onboardingdesk.crm.CrmModels.Deal;
import com.onboardingdesk.crm.CrmModels.Task;
import com.onboardingdesk.crm.CrmModels.User;
import com.onboardingdesk.service.Dtos.CaseRef;
import com.onboardingdesk.service.Dtos.Owner;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * The two writes: claim a Case, complete a step's Task. Shared by the API and the agent's Confirm.
 *
 * <p>Order of checks for both: who is acting (403), the request (400), the record (404), then the record's state
 * (already done: 200 with nothing written; someone else's: 409), then the version the person saw (409 conflict),
 * and only then the write, which sends that same version in If-Match so the CRM rejects anything changed in between.
 *
 * <p>Every attempt that reaches the record is written to the activity log, whatever happened.
 */
public class WriteService {
    /** Brief: claim at most 3 CRM calls; complete at most 3 plus one per extra page of Tasks. */
    static final int WRITE_BUDGET = 3;

    private final CrmClient crm;
    private final OperatorService operators;
    private final CaseService cases;
    private final ActivityLog activity;
    private final Supplier<String> idempotencyKeys;

    public WriteService(CrmClient crm, OperatorService operators, CaseService cases, ActivityLog activity) {
        this(crm, operators, cases, activity, () -> UUID.randomUUID().toString());
    }

    WriteService(CrmClient crm, OperatorService operators, CaseService cases, ActivityLog activity, Supplier<String> keys) {
        this.crm = crm;
        this.operators = operators;
        this.cases = cases;
        this.activity = activity;
        this.idempotencyKeys = keys;
    }

    // ================================================================ claim

    public CaseRef claim(String caseId, String operatorHeader, Integer version) {
        String email = OperatorService.requireHeader(operatorHeader);
        if (version == null) throw ApiException.badRequest("Send {\"version\": <the Case version you saw>}.");
        String action = "claim";

        try (CallBudget budget = CallBudget.counting()) {
            User op;
            Case kase;
            try {
                Optional<User> cached = operators.cached(email);
                if (cached.isPresent()) {
                    op = cached.get();
                    kase = cases.getCase(caseId);
                } else {
                    // One call for both: who is acting, and the Case as it is now.
                    Map<String, BatchPart> parts = crm.batch(List.of(
                            new BatchRequest("operator", CrmClient.userByEmailPath(email)),
                            new BatchRequest("case", CrmClient.casePath(caseId))));
                    op = operators.resolve(email, parts.get("operator"));
                    kase = casePart(parts.get("case"), caseId);
                }
            } catch (CrmException.Unavailable | CrmException.Rejected e) {
                activity.failure(email, action, caseId, null, "crm_unavailable");
                throw ApiException.crmUnavailable("The CRM is unavailable, so the Case was not claimed. " + e.getMessage());
            }

            Map<String, Object> before = ownerMap(kase);
            if (kase.owner() != null && op.id().equals(kase.owner().id())) {
                return new CaseRef(kase.id(), kase.version(), Owner.of(kase.owner())); // already the operator's
            }
            if (kase.owner() != null && !kase.owner().isQueue()) {
                activity.failure(email, action, caseId, before, "already_claimed");
                Map<String, Object> extra = new LinkedHashMap<>();
                extra.put("owner", Owner.of(kase.owner()));
                throw new ApiException(409, "already_claimed", kase.owner().name() + " already owns this Case.", extra);
            }
            if (kase.version() != version) {
                activity.failure(email, action, caseId, before, "conflict");
                throw ApiException.conflict("This Case", personName(kase), kase.lastModifiedAt());
            }

            String key = idempotencyKeys.get();
            Case updated = write(email, action, caseId, before, budget, WRITE_BUDGET,
                    () -> crm.patchCaseOwner(caseId, op.id(), version, key), "This Case");
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("owner", op.name());
            activity.success(email, action, caseId, before, after);
            return new CaseRef(updated.id(), updated.version(), Owner.of(updated.owner()));
        }
    }

    // ================================================================ complete

    public ChecklistItem complete(String caseId, String stepKey, String operatorHeader, Integer version) {
        Step step = Step.byKey(stepKey).orElseThrow(() -> ApiException.badRequest("No checklist step is called " + stepKey + "."));
        if (!step.taskBacked()) {
            throw new ApiException(400, "not_completable", "The " + step.key() + " step is not backed by a Task, so it can't be completed here.");
        }
        String email = OperatorService.requireHeader(operatorHeader);
        if (version == null) throw ApiException.badRequest("Send {\"version\": <the Task version you saw>}.");
        String action = "complete:" + step.key();

        try (CallBudget budget = CallBudget.counting()) {
            Case kase;
            Source<List<Task>> tasks;
            Source<Deal> deal = Source.absent();
            int baseReads = 1;
            try {
                List<BatchRequest> requests = new ArrayList<>();
                Optional<User> cached = operators.cached(email);
                if (cached.isEmpty()) requests.add(new BatchRequest("operator", CrmClient.userByEmailPath(email)));
                requests.add(new BatchRequest("case", CrmClient.casePath(caseId)));
                requests.add(new BatchRequest("tasks", CrmClient.tasksPath(caseId)));
                Map<String, BatchPart> parts = crm.batch(requests);
                if (cached.isEmpty()) operators.resolve(email, parts.get("operator"));
                kase = casePart(parts.get("case"), caseId);
                tasks = cases.allTasks(caseId, parts.get("tasks"));
                if (tasks.isUnavailable()) throw new CrmException.Unavailable("The Case's tasks could not be read.");
                if (step == Step.ONLINE_ORDERING) {
                    if (kase.dealId() != null) {
                        baseReads++;
                        deal = Source.loaded(crm.getDeal(kase.dealId()));
                    }
                }
            } catch (CrmException.Unavailable | CrmException.Rejected | CrmException.NotFound e) {
                activity.failure(email, action, caseId, null, "crm_unavailable");
                throw ApiException.crmUnavailable("The CRM is unavailable, so nothing was completed. " + e.getMessage());
            }
            if (step == Step.ONLINE_ORDERING && (!deal.isLoaded() || !ChecklistRules.boughtOnlineOrdering(deal.value()))) {
                throw new ApiException(400, "not_completable", "Online ordering doesn't apply to this restaurant.");
            }

            int extraPages = budget.used() - baseReads;
            Task task = ChecklistRules.findTask(step, tasks.value()).orElse(null);
            if (task == null) {
                activity.failure(email, action, caseId, null, "no_task");
                throw new ApiException(409, "no_task", "This Case has no open or completed \"" + step.subjects().get(0) + "\" task.");
            }
            Map<String, Object> before = statusMap(task, task.status());
            ChecklistRules.Inputs inputs = new ChecklistRules.Inputs(kase, Source.unavailable(), deal, tasks, cases.today());
            if (ChecklistRules.COMPLETED.equals(task.status())) {
                return ChecklistRules.evaluate(step, inputs); // already done: nothing written
            }
            if (task.version() != version) {
                activity.failure(email, action, caseId, before, "conflict");
                throw ApiException.conflict("This task", task.lastModifiedBy() == null ? null : task.lastModifiedBy().name(), task.lastModifiedAt());
            }

            String key = idempotencyKeys.get();
            Task updated = write(email, action, caseId, before, budget, WRITE_BUDGET + extraPages,
                    () -> crm.patchTaskStatus(task.id(), ChecklistRules.COMPLETED, version, key), "This task");
            activity.success(email, action, caseId, before, statusMap(updated, updated.status()));

            List<Task> now = new ArrayList<>(tasks.value());
            now.replaceAll(t -> t.id().equals(updated.id()) ? updated : t);
            return ChecklistRules.evaluate(step, new ChecklistRules.Inputs(kase, Source.unavailable(), deal, Source.loaded(now), cases.today()));
        }
    }

    // ================================================================ the write itself

    /**
     * Sends the write once. On a timeout (the CRM may have applied it) it asks again with the same Idempotency-Key,
     * if the call budget allows: the CRM then answers with the first result without applying it twice, or applies it
     * now. If that can't settle it, the answer is write_unconfirmed: we never claim a success we didn't see.
     */
    private <T> T write(String email, String action, String caseId, Map<String, Object> before, CallBudget budget,
                        int allowedCalls, Supplier<T> send, String what) {
        try {
            try {
                return send.get();
            } catch (CrmException.WriteTimeout first) {
                if (budget.used() >= allowedCalls) throw first;
                return send.get();
            }
        } catch (CrmException.VersionMismatch e) {
            activity.failure(email, action, caseId, before, "conflict");
            throw ApiException.conflict(what, e.changedBy(), e.changedAt());
        } catch (CrmException.WriteTimeout e) {
            activity.failure(email, action, caseId, before, "write_unconfirmed");
            throw new ApiException(503, "write_unconfirmed",
                    "The CRM did not confirm the change. It may or may not have been applied; reload to see where it stands.");
        } catch (CrmException e) {
            activity.failure(email, action, caseId, before, "crm_unavailable");
            throw ApiException.crmUnavailable("The CRM is unavailable, so the change was not made. " + e.getMessage());
        }
    }

    private Case casePart(BatchPart part, String caseId) {
        if (part == null) throw new CrmException.Unavailable("The CRM did not return the Case.");
        if (part.status() == 404) throw ApiException.notFound("No Case " + caseId + ".");
        if (!part.ok()) throw new CrmException.Unavailable("The Case could not be read (the CRM answered " + part.status() + ").");
        return crm.convert(part.body(), Case.class);
    }

    private static Map<String, Object> ownerMap(Case kase) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("owner", kase.owner() == null ? null : kase.owner().name());
        return m;
    }

    private static Map<String, Object> statusMap(Task task, String status) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("status", status);
        m.put("taskId", task.id());
        return m;
    }

    private static String personName(Case kase) {
        return kase.lastModifiedBy() == null ? null : kase.lastModifiedBy().name();
    }
}
