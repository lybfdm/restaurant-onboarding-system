package com.onboardingdesk.checklist;

import com.onboardingdesk.crm.CrmModels.Account;
import com.onboardingdesk.crm.CrmModels.AccountRef;
import com.onboardingdesk.crm.CrmModels.Case;
import com.onboardingdesk.crm.CrmModels.Contact;
import com.onboardingdesk.crm.CrmModels.Deal;
import com.onboardingdesk.crm.CrmModels.LineItem;
import com.onboardingdesk.crm.CrmModels.Owner;
import com.onboardingdesk.crm.CrmModels.Person;
import com.onboardingdesk.crm.CrmModels.Task;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChecklistRulesTest {
    static final LocalDate TODAY = LocalDate.parse("2026-11-09");
    static final Owner PERSON = new Owner("usr_1", "Ava Nguyen", "user");
    static final Owner QUEUE = new Owner("que_1", "Onboarding Queue", "queue");

    // ------------------------------------------------------------ builders

    static Case kase(Owner owner) {
        return new Case("cas_1", "00100442", "In Progress", false, "2026-10-01T15:00:00Z",
                new AccountRef("acc_1", "Corner Bowl Sushi"), "dea_1", owner, 3, new Person("usr_2", "Ben Carter"), "2026-10-01T15:00:00Z");
    }

    static Account account(String restaurantId, Contact... contacts) {
        return new Account("acc_1", "Corner Bowl Sushi", restaurantId, "Denver", List.of(contacts));
    }

    static Contact contract(String email) {
        return new Contact("con_" + email, "Rosa Park", email, "+1 555 0142", "contract");
    }

    static Contact other(String email) {
        return new Contact("con_o", "Sam Silva", email, null, "other");
    }

    static Deal deal(String taxRate, String... products) {
        List<LineItem> items = new ArrayList<>();
        for (String p : products) items.add(new LineItem(p, 1));
        return new Deal("dea_1", "acc_1", "Corner Bowl Sushi - New Restaurant", taxRate, items);
    }

    static int seq = 0;

    static Task task(String subject, String status, String createdAt) {
        return task(subject, status, createdAt, null);
    }

    static Task task(String subject, String status, String createdAt, String dueDate) {
        seq++;
        return new Task("tsk_" + seq, "cas_1", subject, status, dueDate, createdAt, null, 1, new Person("usr_2", "Ben Carter"), createdAt);
    }

    static List<ChecklistItem> eval(Case c, Source<Account> a, Source<Deal> d, Source<List<Task>> t) {
        return ChecklistRules.evaluate(new ChecklistRules.Inputs(c, a, d, t, TODAY));
    }

    static ChecklistItem item(List<ChecklistItem> items, Step step) {
        return items.get(step.ordinal());
    }

    static List<ChecklistItem> standard(List<Task> tasks) {
        return eval(kase(PERSON), Source.loaded(account("10412", contract("a@x.invalid"))),
                Source.loaded(deal("8.875", "POS Growth", "Online Ordering Monthly")), Source.loaded(tasks));
    }

    // ------------------------------------------------------------ shape

    @Test
    void eightItemsInOrder() {
        List<ChecklistItem> items = standard(List.of());
        assertEquals(List.of("claimed", "restaurant_linked", "owner_contact", "tax_rate", "equipment_ordered",
                "kickoff_held", "online_ordering", "ready"), items.stream().map(ChecklistItem::key).toList());
    }

    // ------------------------------------------------------------ 1 claimed

    @Test
    void claimedByAPersonOrWaitingInAQueue() {
        assertEquals(Status.OK, item(eval(kase(PERSON), Source.loaded(account("1")), Source.absent(), Source.loaded(List.of())), Step.CLAIMED).status());
        assertEquals(Status.TODO, item(eval(kase(QUEUE), Source.loaded(account("1")), Source.absent(), Source.loaded(List.of())), Step.CLAIMED).status());
    }

    // ------------------------------------------------------------ 2 restaurant_linked

    @Test
    void restaurantNotCreatedYetIsTodo() {
        ChecklistItem i = item(eval(kase(PERSON), Source.loaded(account(null)), Source.absent(), Source.loaded(List.of())), Step.RESTAURANT_LINKED);
        assertEquals(Status.TODO, i.status());
        assertEquals("Restaurant not created yet", i.message());
        assertEquals(Status.OK, item(standard(List.of()), Step.RESTAURANT_LINKED).status());
    }

    // ------------------------------------------------------------ 3 owner_contact

    @Test
    void ownerContactNeedsAContractContactWithAnEmail() {
        assertEquals(Status.OK, ownerContact(contract(null), contract("a@x.invalid")));
        assertEquals(Status.WARN, ownerContact(contract(null), other("o@x.invalid")));
        assertEquals(Status.WARN, ownerContact(contract("  ")));
        assertEquals(Status.FAIL, ownerContact(other("o@x.invalid")));
        assertEquals(Status.FAIL, ownerContact());
    }

    @Test
    void ownerContactMessageNeverHoldsTheEmail() {
        ChecklistItem i = item(standard(List.of()), Step.OWNER_CONTACT);
        assertFalse(i.message().contains("@"));
    }

    private Status ownerContact(Contact... contacts) {
        return item(eval(kase(PERSON), Source.loaded(account("1", contacts)), Source.absent(), Source.loaded(List.of())), Step.OWNER_CONTACT).status();
    }

    // ------------------------------------------------------------ 4 tax_rate

    @Test
    void taxRateOkWithThePercentInTheMessage() {
        ChecklistItem i = taxItem("0.08875");
        assertEquals(Status.OK, i.status());
        assertTrue(i.message().contains("8.875%"), i.message());
        assertEquals(Status.OK, taxItem(" 9.5 ").status());
        assertEquals(Status.OK, taxItem("2").status());
        assertEquals(Status.OK, taxItem("15%").status());
    }

    @Test
    void taxRateNeedsReviewForAnythingElse() {
        for (String s : new String[]{"16", "1.0825", "TBD", "", "see notes", "0", "1", null}) {
            ChecklistItem i = taxItem(s);
            assertEquals(Status.WARN, i.status(), "\"" + s + "\"");
            assertTrue(i.message().contains("needs review"));
        }
    }

    @Test
    void taxRateTodoWithoutADealAndUnknownWhenTheDealFailed() {
        assertEquals(Status.TODO, item(eval(kase(PERSON), Source.loaded(account("1")), Source.absent(), Source.loaded(List.of())), Step.TAX_RATE).status());
        assertEquals(Status.UNKNOWN, item(eval(kase(PERSON), Source.loaded(account("1")), Source.unavailable(), Source.loaded(List.of())), Step.TAX_RATE).status());
    }

    private ChecklistItem taxItem(String text) {
        return item(eval(kase(PERSON), Source.loaded(account("1")), Source.loaded(deal(text, "POS Starter")), Source.loaded(List.of())), Step.TAX_RATE);
    }

    // ------------------------------------------------------------ 5 equipment_ordered

    @Test
    void equipmentUsesTheNewestOfEitherSubjectIgnoringCaseAndSpaces() {
        Task older = task("Order Equipment", "Not Started", "2026-10-01T00:00:00Z");
        Task newer = task("  order equipment - 3pl ", "Completed", "2026-10-05T00:00:00Z");
        ChecklistItem i = item(standard(List.of(older, newer)), Step.EQUIPMENT_ORDERED);
        assertEquals(Status.OK, i.status());
        assertEquals(newer.id(), i.task().id());
        assertFalse(i.completable());
    }

    @Test
    void equipmentOpenIsTodoAndCompletable() {
        Task t = task("Order Equipment", "In Progress", "2026-10-01T00:00:00Z");
        ChecklistItem i = item(standard(List.of(t)), Step.EQUIPMENT_ORDERED);
        assertEquals(Status.TODO, i.status());
        assertTrue(i.completable());
        assertEquals(t.version(), i.task().version());
    }

    @Test
    void canceledTasksAreLeftOutEvenWhenNewer() {
        Task open = task("Order Equipment", "Not Started", "2026-10-01T00:00:00Z");
        Task canceled = task("Order Equipment", "Canceled", "2026-10-09T00:00:00Z");
        ChecklistItem i = item(standard(List.of(open, canceled)), Step.EQUIPMENT_ORDERED);
        assertEquals(open.id(), i.task().id());
    }

    @Test
    void noTaskIsTodoAndNotCompletable() {
        Task noise = task("Order Equipment please", "Not Started", "2026-10-01T00:00:00Z");
        ChecklistItem i = item(standard(List.of(noise)), Step.EQUIPMENT_ORDERED);
        assertEquals(Status.TODO, i.status());
        assertFalse(i.completable());
        assertNull(i.task());
    }

    // ------------------------------------------------------------ 6 kickoff_held

    @Test
    void kickoffOverdueIsWarnWithDays() {
        ChecklistItem i = item(standard(List.of(task("Conduct Kickoff Meeting", "Not Started", "2026-10-01T00:00:00Z", "2026-11-06"))), Step.KICKOFF_HELD);
        assertEquals(Status.WARN, i.status());
        assertEquals(Integer.valueOf(3), i.overdueDays());
        assertTrue(i.completable());
    }

    @Test
    void kickoffDueTodayOrLaterOrWithoutDateIsTodo() {
        for (String due : new String[]{"2026-11-09", "2026-11-12", null}) {
            ChecklistItem i = item(standard(List.of(task("Conduct Kickoff Meeting", "Not Started", "2026-10-01T00:00:00Z", due))), Step.KICKOFF_HELD);
            assertEquals(Status.TODO, i.status(), "due " + due);
            assertNull(i.overdueDays());
        }
    }

    @Test
    void kickoffRebookedUsesTheNewestNonCanceledTask() {
        Task canceled = task("Conduct Kickoff Meeting", "Canceled", "2026-11-09T01:00:00Z", "2026-10-31");
        Task rebooked = task("Conduct Kickoff Meeting", "Not Started", "2026-11-09T00:00:00Z", "2026-11-08");
        ChecklistItem i = item(standard(List.of(rebooked, canceled)), Step.KICKOFF_HELD);
        assertEquals(rebooked.id(), i.task().id());
        assertEquals(Integer.valueOf(1), i.overdueDays());
    }

    @Test
    void kickoffCompletedIsOkEvenIfLate() {
        ChecklistItem i = item(standard(List.of(task("Conduct Kickoff Meeting", "Completed", "2026-10-01T00:00:00Z", "2026-11-01"))), Step.KICKOFF_HELD);
        assertEquals(Status.OK, i.status());
        assertNull(i.overdueDays());
    }

    // ------------------------------------------------------------ 7 online_ordering

    @Test
    void onlineOrderingOnlyAppliesWhenBought() {
        Task t = task("Set Up Online Ordering", "Not Started", "2026-10-01T00:00:00Z");
        List<ChecklistItem> notBought = eval(kase(PERSON), Source.loaded(account("1")), Source.loaded(deal("8", "POS Starter", "Kiosk")), Source.loaded(List.of(t)));
        assertEquals(Status.NA, item(notBought, Step.ONLINE_ORDERING).status());
        assertFalse(item(notBought, Step.ONLINE_ORDERING).completable());
        List<ChecklistItem> noDeal = eval(kase(PERSON), Source.loaded(account("1")), Source.absent(), Source.loaded(List.of(t)));
        assertEquals(Status.NA, item(noDeal, Step.ONLINE_ORDERING).status());

        List<ChecklistItem> bought = eval(kase(PERSON), Source.loaded(account("1")), Source.loaded(deal("8", "Online Ordering Annually")), Source.loaded(List.of(t)));
        assertEquals(Status.TODO, item(bought, Step.ONLINE_ORDERING).status());
        assertTrue(item(bought, Step.ONLINE_ORDERING).completable());
    }

    @Test
    void onlineOrderingUnknownWhenTheDealOrTasksFailed() {
        assertEquals(Status.UNKNOWN, item(eval(kase(PERSON), Source.loaded(account("1")), Source.unavailable(), Source.loaded(List.of())), Step.ONLINE_ORDERING).status());
        assertEquals(Status.UNKNOWN, item(eval(kase(PERSON), Source.loaded(account("1")), Source.loaded(deal("8", "Online Ordering Monthly")), Source.unavailable()), Step.ONLINE_ORDERING).status());
        // Not bought: N/A even when the tasks failed.
        assertEquals(Status.NA, item(eval(kase(PERSON), Source.loaded(account("1")), Source.loaded(deal("8", "POS Starter")), Source.unavailable()), Step.ONLINE_ORDERING).status());
    }

    // ------------------------------------------------------------ 8 ready, and partial failures

    @Test
    void readyOnlyWhenEverythingIsOkOrNa() {
        List<Task> done = List.of(task("Order Equipment", "Completed", "2026-10-01T00:00:00Z"),
                task("Conduct Kickoff Meeting", "Completed", "2026-10-01T00:00:00Z"));
        List<ChecklistItem> items = eval(kase(PERSON), Source.loaded(account("1", contract("a@x.invalid"))),
                Source.loaded(deal("8.875", "POS Starter")), Source.loaded(done));
        assertEquals(Status.OK, item(items, Step.READY).status());
    }

    @Test
    void readyIsTodoBeforeUnknown() {
        List<ChecklistItem> items = eval(kase(QUEUE), Source.unavailable(), Source.loaded(deal("8", "POS Starter")), Source.loaded(List.of()));
        assertEquals(Status.TODO, item(items, Step.READY).status());
    }

    @Test
    void readyIsUnknownWhenOnlyUnknownsRemain() {
        List<Task> done = List.of(task("Order Equipment", "Completed", "2026-10-01T00:00:00Z"),
                task("Conduct Kickoff Meeting", "Completed", "2026-10-01T00:00:00Z"));
        List<ChecklistItem> items = eval(kase(PERSON), Source.loaded(account("1", contract("a@x.invalid"))), Source.unavailable(), Source.loaded(done));
        assertEquals(Status.UNKNOWN, item(items, Step.TAX_RATE).status());
        assertEquals(Status.UNKNOWN, item(items, Step.READY).status());
    }

    @Test
    void aFailedSourceOnlyAffectsTheItemsThatNeedIt() {
        List<ChecklistItem> items = eval(kase(PERSON), Source.unavailable(), Source.loaded(deal("8.875", "POS Starter")),
                Source.loaded(List.of(task("Order Equipment", "Completed", "2026-10-01T00:00:00Z"))));
        assertEquals(Status.OK, item(items, Step.CLAIMED).status());
        assertEquals(Status.UNKNOWN, item(items, Step.RESTAURANT_LINKED).status());
        assertEquals(Status.UNKNOWN, item(items, Step.OWNER_CONTACT).status());
        assertEquals(Status.OK, item(items, Step.TAX_RATE).status());
        assertEquals(Status.OK, item(items, Step.EQUIPMENT_ORDERED).status());

        List<ChecklistItem> noTasks = eval(kase(PERSON), Source.loaded(account("1")), Source.absent(), Source.unavailable());
        assertEquals(Status.UNKNOWN, item(noTasks, Step.EQUIPMENT_ORDERED).status());
        assertEquals(Status.UNKNOWN, item(noTasks, Step.KICKOFF_HELD).status());
        assertNotNull(item(noTasks, Step.KICKOFF_HELD).message());
    }
}
