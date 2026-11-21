package com.onboardingdesk.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.onboardingdesk.checklist.ChecklistItem;
import com.onboardingdesk.checklist.Status;
import com.onboardingdesk.crm.CrmException;
import com.onboardingdesk.service.Dtos.ActivityRow;
import com.onboardingdesk.service.Dtos.CaseDetail;
import com.onboardingdesk.service.Dtos.CaseListItem;
import com.onboardingdesk.service.Dtos.CaseRef;
import com.onboardingdesk.support.MockCrm;
import com.onboardingdesk.support.TestApp;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.onboardingdesk.support.TestApp.AVA;
import static com.onboardingdesk.support.TestApp.BEN;
import static com.onboardingdesk.support.TestApp.CHLOE;
import static com.onboardingdesk.support.TestApp.IRIS_INACTIVE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Runs the services against the real mock CRM (node mock-crm/server.mjs), dev data, the README's clock.
 * Case ids below are from the deterministic dev fixture; the app itself relies on none of them.
 */
class AgainstMockCrmTest {
    static final String UNCLAIMED = "cas_0036";      // Corner Bowl Sushi, in the Onboarding Queue
    static final String MANY_TASKS = "cas_0055";     // 117 tasks: two pages
    static final String DEAL_FAILS = "cas_0053";     // its Deal answers 500
    static final String WRITE_TIMES_OUT = "cas_0059"; // its newest "Order Equipment" task answers 504 once, after applying

    static MockCrm mock;
    TestApp app;

    @BeforeAll
    static void startMock() {
        assumeTrue(MockCrm.available(), "node or mock-crm/server.mjs not found");
        mock = MockCrm.shared();
    }

    @BeforeEach
    void fresh() {
        mock.reset();
        app = new TestApp(mock);
    }

    private <T> T counted(java.util.function.Supplier<T> call, int maxCalls) {
        mock.resetStats();
        T result = call.get();
        int calls = mock.calls();
        assertTrue(calls <= maxCalls, "made " + calls + " CRM calls, budget " + maxCalls + ": " + mock.stats());
        return result;
    }

    // ------------------------------------------------------------ users, list

    @Test
    void usersAreTheActiveOnesInOneCall() {
        var users = counted(() -> app.operators.activeUsers(), 1);
        assertEquals(8, users.size());
        assertTrue(users.stream().noneMatch(u -> u.email().equals(IRIS_INACTIVE)));
    }

    @Test
    void listIsEveryOpenCaseWithinBudget() {
        // 61 open Cases: 2 pages + 1 per 100 Cases + 1 = 4 at most.
        List<CaseListItem> list = counted(() -> app.cases.listOpen("all", null), 4);
        assertEquals(61, list.size());
        CaseListItem many = list.stream().filter(c -> c.id().equals(MANY_TASKS)).findFirst().orElseThrow();
        assertEquals(mock.record("case", MANY_TASKS).path("openTaskCount").asInt(), many.openTaskCount());
        CaseListItem unclaimed = list.stream().filter(c -> c.id().equals(UNCLAIMED)).findFirst().orElseThrow();
        assertTrue(unclaimed.owner().isQueue());
        assertEquals("Corner Bowl Sushi", unclaimed.restaurantName());
        assertTrue(list.stream().allMatch(c -> c.ageDays() >= 0));
    }

    @Test
    void mineIsTheOperatorsOpenCases() {
        List<CaseListItem> mine = counted(() -> app.cases.listOpen("mine", CHLOE), 3);
        assertFalse(mine.isEmpty());
        assertTrue(mine.stream().allMatch(c -> c.owner().id().equals("usr_0003")));
        assertTrue(mine.stream().anyMatch(c -> c.id().equals(MANY_TASKS)));
    }

    @Test
    void mineNeedsAnActiveOperator() {
        assertEquals(403, assertThrows(ApiException.class, () -> app.cases.listOpen("mine", null)).status());
        assertEquals(403, assertThrows(ApiException.class, () -> app.cases.listOpen("mine", "nobody@x.test")).status());
        assertEquals(403, assertThrows(ApiException.class, () -> app.cases.listOpen("mine", IRIS_INACTIVE)).status());
        assertEquals(400, assertThrows(ApiException.class, () -> app.cases.listOpen("everything", AVA)).status());
    }

    // ------------------------------------------------------------ case page

    @Test
    void casePageInTwoCalls() {
        CaseDetail d = counted(() -> app.cases.detail(UNCLAIMED), 2);
        assertEquals(8, d.checklist().size());
        assertEquals(List.of(), d.unavailable());
        assertEquals(Status.TODO, d.checklist().get(0).status());
    }

    @Test
    void casePageReadsEveryTaskPage() {
        CaseDetail d = counted(() -> app.cases.detail(MANY_TASKS), 3);
        ChecklistItem kickoff = d.checklist().get(5);
        assertEquals("kickoff_held", kickoff.key());
        assertEquals(Status.OK, kickoff.status(), "the newest kickoff task is on the second page and is Completed");
    }

    @Test
    void aFailedDealIsUnknownNotMissing() {
        CaseDetail d = app.cases.detail(DEAL_FAILS);
        assertEquals(List.of("deal"), d.unavailable());
        assertEquals(Status.UNKNOWN, d.checklist().get(3).status());
        assertEquals(Status.UNKNOWN, d.checklist().get(6).status());
        assertEquals(Status.OK, d.checklist().get(0).status());
    }

    @Test
    void unknownCaseIs404AndOutageIsUnavailable() {
        assertEquals(404, assertThrows(ApiException.class, () -> app.cases.detail("cas_9999")).status());
        mock.down(true);
        try {
            assertThrows(CrmException.Unavailable.class, () -> app.cases.detail(UNCLAIMED));
            assertThrows(CrmException.Unavailable.class, () -> app.cases.listOpen("all", null));
        } finally {
            mock.down(false);
        }
    }

    // ------------------------------------------------------------ claim

    @Test
    void claimWritesOnceWithinBudgetAndIsLogged() {
        CaseRef ref = counted(() -> app.writes.claim(UNCLAIMED, AVA, 1), 3);
        assertEquals("usr_0001", ref.owner().id());
        assertEquals(2, ref.version());
        assertEquals(1, mock.writes().size());

        ActivityRow row = app.activity.list(null, 1, 10).rows().get(0);
        assertEquals("claim", row.action());
        assertEquals("success", row.result());
        assertEquals(AVA, row.operator());
        assertEquals(Map.of("owner", "Onboarding Queue"), row.before());
        assertEquals(Map.of("owner", "Ava Nguyen"), row.after());

        // Again: already hers, nothing written.
        CaseRef again = app.writes.claim(UNCLAIMED, AVA, 1);
        assertEquals(2, again.version());
        assertEquals(1, mock.writes().size());
    }

    @Test
    void claimWithAColdOperatorCacheStillFits() {
        counted(() -> app.writes.claim(UNCLAIMED, " Ava.Nguyen@Onboarding-Desk.test ", 1), 3);
        assertEquals(1, mock.writes().size());
    }

    @Test
    void someoneElsesCaseIsAlreadyClaimed() {
        app.writes.claim(UNCLAIMED, AVA, 1);
        ApiException e = assertThrows(ApiException.class, () -> app.writes.claim(UNCLAIMED, BEN, 2));
        assertEquals(409, e.status());
        assertEquals("already_claimed", e.code());
        assertEquals("Ava Nguyen", ((Dtos.Owner) e.body().get("owner")).name());
        assertEquals("already_claimed", app.activity.list(UNCLAIMED, 1, 10).rows().get(0).error());
    }

    @Test
    void aChangeYouDidntSeeIsAConflictAndNothingIsWritten() {
        mock.touch("case", UNCLAIMED, "usr_0002", "{}");
        ApiException e = assertThrows(ApiException.class, () -> app.writes.claim(UNCLAIMED, AVA, 1));
        assertEquals(409, e.status());
        assertEquals("conflict", e.code());
        assertEquals("Ben Carter", e.body().get("changedBy"));
        assertTrue(e.body().get("changedAt") != null);
        assertEquals(0, mock.writes().size());
        ActivityRow row = app.activity.list(UNCLAIMED, 1, 10).rows().get(0);
        assertEquals("failed", row.result());
        assertEquals("conflict", row.error());
        assertNull(row.after());
    }

    @Test
    void claimDuringAnOutageIs503AndLogged() {
        app.operators.resolve(AVA); // warm cache, as after the UI's first load
        mock.down(true);
        try {
            ApiException e = assertThrows(ApiException.class, () -> app.writes.claim(UNCLAIMED, AVA, 1));
            assertEquals(503, e.status());
            assertEquals("crm_unavailable", e.code());
        } finally {
            mock.down(false);
        }
        ActivityRow row = app.activity.list(null, 1, 10).rows().get(0);
        assertEquals("failed", row.result());
        assertEquals("crm_unavailable", row.error());
        assertEquals(0, mock.writes().size());
    }

    @Test
    void writesNeedAnActiveOperator() {
        assertEquals(403, assertThrows(ApiException.class, () -> app.writes.claim(UNCLAIMED, null, 1)).status());
        assertEquals(403, assertThrows(ApiException.class, () -> app.writes.claim(UNCLAIMED, IRIS_INACTIVE, 1)).status());
        assertEquals(400, assertThrows(ApiException.class, () -> app.writes.claim(UNCLAIMED, AVA, null)).status());
        assertEquals(404, assertThrows(ApiException.class, () -> app.writes.claim("cas_9999", AVA, 1)).status());
        assertEquals(0, mock.writes().size());
    }

    // ------------------------------------------------------------ complete

    @Test
    void completeWritesOnceAndAnswersWithTheItem() {
        ChecklistItem before = completableItem(UNCLAIMED);
        ChecklistItem after = counted(() -> app.writes.complete(UNCLAIMED, before.key(), AVA, before.task().version()), 3);
        assertEquals(Status.OK, after.status());
        assertFalse(after.completable());
        assertEquals("Completed", after.task().status());
        assertEquals(before.task().version() + 1, after.task().version());
        assertEquals(1, mock.writes().size());

        ActivityRow row = app.activity.list(UNCLAIMED, 1, 10).rows().get(0);
        assertEquals("complete:" + before.key(), row.action());
        assertEquals("success", row.result());

        // Already completed: 200, nothing written.
        app.writes.complete(UNCLAIMED, before.key(), AVA, before.task().version());
        assertEquals(1, mock.writes().size());
    }

    @Test
    void completeAStaleTaskIsAConflict() {
        ChecklistItem item = completableItem(UNCLAIMED);
        mock.touch("task", item.task().id(), "usr_0005", "{\"status\":\"In Progress\"}");
        ApiException e = assertThrows(ApiException.class, () -> app.writes.complete(UNCLAIMED, item.key(), AVA, item.task().version()));
        assertEquals("conflict", e.code());
        assertEquals("Elena Kowalski", e.body().get("changedBy"));
        assertEquals(0, mock.writes().size());
    }

    @Test
    void aTimedOutWriteIsSettledWithoutCompletingTwice() {
        CaseDetail d = app.cases.detail(WRITE_TIMES_OUT);
        ChecklistItem equipment = d.checklist().get(4);
        assertTrue(equipment.completable());
        ChecklistItem after = counted(() -> app.writes.complete(WRITE_TIMES_OUT, "equipment_ordered", AVA, equipment.task().version()), 3);
        assertEquals(Status.OK, after.status());
        JsonNode writes = mock.writes();
        assertEquals(1, writes.size(), "applied exactly once: " + writes);
        assertEquals("success", app.activity.list(WRITE_TIMES_OUT, 1, 10).rows().get(0).result());
    }

    @Test
    void stepsWithoutATaskAreNotCompletable() {
        ApiException e = assertThrows(ApiException.class, () -> app.writes.complete(UNCLAIMED, "claimed", AVA, 1));
        assertEquals(400, e.status());
        assertEquals("not_completable", e.code());
        assertEquals("bad_request", assertThrows(ApiException.class, () -> app.writes.complete(UNCLAIMED, "nope", AVA, 1)).code());
    }

    // ------------------------------------------------------------ activity

    @Test
    void activityIsNewestFirstFilteredAndPaged() {
        app.writes.claim(UNCLAIMED, AVA, 1);
        assertThrows(ApiException.class, () -> app.writes.claim(UNCLAIMED, BEN, 2));
        assertThrows(ApiException.class, () -> app.writes.claim(MANY_TASKS, AVA, 99));
        var all = app.activity.list(null, 1, 50);
        assertEquals(3, all.total());
        assertEquals(MANY_TASKS, all.rows().get(0).caseId());
        assertEquals(2, app.activity.list(UNCLAIMED, 1, 50).total());
        var page2 = app.activity.list(null, 2, 2);
        assertEquals(1, page2.rows().size());
        assertEquals("success", page2.rows().get(0).result());
    }

    private ChecklistItem completableItem(String caseId) {
        return app.cases.detail(caseId).checklist().stream().filter(ChecklistItem::completable).findFirst()
                .orElseThrow(() -> new AssertionError("no completable step on " + caseId));
    }
}
