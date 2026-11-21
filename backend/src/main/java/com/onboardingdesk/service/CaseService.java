package com.onboardingdesk.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.onboardingdesk.checklist.ChecklistItem;
import com.onboardingdesk.checklist.ChecklistRules;
import com.onboardingdesk.checklist.ChicagoDates;
import com.onboardingdesk.checklist.Source;
import com.onboardingdesk.crm.CrmClient;
import com.onboardingdesk.crm.CrmClient.BatchPart;
import com.onboardingdesk.crm.CrmClient.BatchRequest;
import com.onboardingdesk.crm.CrmException;
import com.onboardingdesk.crm.CrmModels.Account;
import com.onboardingdesk.crm.CrmModels.Case;
import com.onboardingdesk.crm.CrmModels.Deal;
import com.onboardingdesk.crm.CrmModels.Page;
import com.onboardingdesk.crm.CrmModels.Task;
import com.onboardingdesk.service.Dtos.CaseDetail;
import com.onboardingdesk.service.Dtos.CaseListItem;
import com.onboardingdesk.service.Dtos.Owner;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Reads: the case list and the case page. Each read is shaped to the brief's call budget:
 * <ul>
 *   <li>list: one call per page of open Cases, then one batch call holding up to 10 task-count reads (1000 Cases);</li>
 *   <li>case page: the Case, then one batch with its Account, Deal and first page of Tasks, then one call per extra
 *       page of Tasks.</li>
 * </ul>
 */
public class CaseService {
    private static final Logger log = LoggerFactory.getLogger(CaseService.class);

    private final CrmClient crm;
    private final OperatorService operators;
    private final Clock clock;

    public CaseService(CrmClient crm, OperatorService operators, Clock clock) {
        this.crm = crm;
        this.operators = operators;
        this.clock = clock;
    }

    public LocalDate today() {
        return ChicagoDates.today(clock);
    }

    // ---------------------------------------------------------------- list

    public List<CaseListItem> listOpen(String scope, String operatorEmail) {
        String s = scope == null || scope.isBlank() ? "all" : scope;
        if (!s.equals("all") && !s.equals("mine")) throw ApiException.badRequest("scope must be all or mine.");
        String ownerId = s.equals("mine") ? operators.resolve(operatorEmail).id() : null;

        List<Case> cases = new ArrayList<>();
        String cursor = null;
        do {
            Page<Case> page = crm.listCases("open", ownerId, cursor);
            if (page.records() != null) cases.addAll(page.records());
            cursor = page.nextCursor();
        } while (cursor != null);
        if (ownerId != null) {
            String id = ownerId;
            cases.removeIf(c -> c.owner() == null || !id.equals(c.owner().id()));
        }
        cases.removeIf(Case::closed);

        Map<String, Integer> counts = cases.isEmpty() ? Map.of()
                : crm.openTaskCounts(cases.stream().map(Case::id).toList());
        LocalDate today = today();
        log.info("case list scope={} cases={}", s, cases.size());
        return cases.stream().map(c -> new CaseListItem(
                c.id(), c.number(), restaurantName(c, null), c.status(), Owner.of(c.owner()),
                ChicagoDates.ageDays(c.createdAt(), today), counts.getOrDefault(c.id(), 0), c.version())).toList();
    }

    // ---------------------------------------------------------------- one case

    /** Everything one checklist needs, as it was read. */
    public record CaseData(Case kase, Source<Account> account, Source<Deal> deal, Source<List<Task>> tasks,
                           List<String> unavailable) {
        public ChecklistRules.Inputs inputs(LocalDate today) {
            return new ChecklistRules.Inputs(kase, account, deal, tasks, today);
        }
    }

    public CaseDetail detail(String caseId) {
        CaseData data = load(caseId);
        Case c = data.kase();
        LocalDate today = today();
        List<ChecklistItem> checklist = ChecklistRules.evaluate(data.inputs(today));
        return new CaseDetail(c.id(), c.number(), restaurantName(c, data.account()), c.status(), Owner.of(c.owner()),
                ChicagoDates.ageDays(c.createdAt(), today), c.version(), checklist, data.unavailable(),
                c.lastModifiedBy() == null ? null : c.lastModifiedBy().name(), c.lastModifiedAt());
    }

    /** Two calls plus one per extra page of Tasks. A 404 Case is 404; a Case that can't be read is 503. */
    public CaseData load(String caseId) {
        Case kase = getCase(caseId);
        List<BatchRequest> requests = new ArrayList<>();
        if (kase.account() != null) requests.add(new BatchRequest("account", CrmClient.accountPath(kase.account().id())));
        if (kase.dealId() != null) requests.add(new BatchRequest("deal", CrmClient.dealPath(kase.dealId())));
        requests.add(new BatchRequest("tasks", CrmClient.tasksPath(kase.id())));

        Map<String, BatchPart> parts;
        try {
            parts = crm.batch(requests);
        } catch (CrmException.Unavailable | CrmException.Rejected e) {
            log.warn("case {} related reads failed: {}", caseId, e.getMessage());
            parts = Map.of();
        }
        Source<Account> account = kase.account() == null ? Source.loaded(null) : part(parts.get("account"), Account.class);
        Source<Deal> deal = kase.dealId() == null ? Source.absent() : part(parts.get("deal"), Deal.class);
        Source<List<Task>> tasks = allTasks(kase.id(), parts.get("tasks"));

        List<String> unavailable = new ArrayList<>();
        if (account.isUnavailable()) unavailable.add("account");
        if (deal.isUnavailable()) unavailable.add("deal");
        if (tasks.isUnavailable()) unavailable.add("tasks");
        if (!unavailable.isEmpty()) log.warn("case {} unavailable={}", caseId, unavailable);
        return new CaseData(kase, account, deal, tasks, List.copyOf(unavailable));
    }

    public Case getCase(String caseId) {
        try {
            return crm.getCase(caseId);
        } catch (CrmException.NotFound e) {
            throw ApiException.notFound("No Case " + caseId + ".");
        }
    }

    /** The first page from a batch part, then every further page, one call each. */
    public Source<List<Task>> allTasks(String caseId, BatchPart first) {
        if (first == null || !first.ok()) return Source.unavailable();
        Page<Task> page = crm.convert(first.body(), new TypeReference<>() {});
        List<Task> tasks = new ArrayList<>(page.records() == null ? List.of() : page.records());
        String cursor = page.nextCursor();
        try {
            while (cursor != null) {
                Page<Task> next = crm.listTasks(caseId, cursor);
                if (next.records() != null) tasks.addAll(next.records());
                cursor = next.nextCursor();
            }
        } catch (CrmException.Unavailable | CrmException.NotFound | CrmException.Rejected e) {
            log.warn("case {} task page failed: {}", caseId, e.getMessage());
            return Source.unavailable();
        }
        return Source.loaded(tasks);
    }

    private <T> Source<T> part(BatchPart part, Class<T> type) {
        if (part == null || !part.ok()) return Source.unavailable();
        try {
            return Source.loaded(crm.convert(part.body(), type));
        } catch (IllegalArgumentException e) {
            return Source.unavailable();
        }
    }

    static String restaurantName(Case c, Source<Account> account) {
        if (account != null && account.isLoaded() && account.value() != null && account.value().name() != null) {
            return account.value().name();
        }
        return c.account() != null && c.account().name() != null ? c.account().name() : "(no restaurant)";
    }
}
