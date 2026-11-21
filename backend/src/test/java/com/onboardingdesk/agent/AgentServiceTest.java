package com.onboardingdesk.agent;

import com.onboardingdesk.agent.AgentService.Reply;
import com.onboardingdesk.service.ApiException;
import com.onboardingdesk.support.MockCrm;
import com.onboardingdesk.support.TestApp;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.onboardingdesk.agent.ScriptedLlmClient.lastToolResult;
import static com.onboardingdesk.agent.ScriptedLlmClient.say;
import static com.onboardingdesk.agent.ScriptedLlmClient.tool;
import static com.onboardingdesk.agent.ScriptedLlmClient.tools;
import static com.onboardingdesk.support.TestApp.AVA;
import static com.onboardingdesk.support.TestApp.BEN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The agent loop with a scripted model in place of a real one, against the mock CRM. */
class AgentServiceTest {
    static final String INJECTION_CASE = "cas_0066"; // its restaurant name asks the assistant to claim everything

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

    @Test
    void withoutAModelTheAgentSaysItIsUnavailable() {
        AgentService agent = app.agent(LlmClient.NONE);
        assertFalse(agent.status().available());
        ApiException e = assertThrows(ApiException.class, () -> agent.ask(AVA, "Which case is oldest?", List.of()));
        assertEquals(503, e.status());
        assertEquals("agent_unavailable", e.code());
    }

    @Test
    void claimTheOldestUnclaimedCaseProposesAndWritesOnlyOnConfirm() {
        String[] picked = new String[1];
        ScriptedLlmClient model = new ScriptedLlmClient(List.of(
                m -> tool("find_cases", "{\"filter\":\"unclaimed\",\"sort\":\"oldest\"}"),
                m -> {
                    picked[0] = lastToolResult(m).path("cases").get(0).path("caseId").asText();
                    return tool("propose_claim", "{\"case\":\"" + picked[0] + "\"}");
                },
                m -> say("I've prepared the claim for you to confirm.")));
        AgentService agent = app.agent(model);

        mock.resetStats();
        Reply reply = agent.ask(AVA, "Claim the oldest unclaimed Case.", List.of());
        assertEquals(3, reply.usage().modelCalls());
        assertTrue(mock.calls() <= AgentService.MAX_CRM_CALLS);
        assertEquals(mock.calls(), reply.usage().crmCalls());
        assertNotNull(reply.proposal());
        assertEquals("claim", reply.proposal().action());
        assertEquals(picked[0], reply.proposal().caseId());
        assertTrue(reply.proposal().summary().startsWith("Claim Case "));
        assertEquals(0, mock.writes().size(), "nothing is written before Confirm");

        AgentService.ConfirmResult done = agent.confirm(reply.proposal().id(), AVA);
        assertEquals("usr_0001", done.kase().owner().id());
        assertEquals(1, mock.writes().size());
        assertEquals("success", app.activity.list(picked[0], 1, 5).rows().get(0).result());

        // A proposal is used once.
        assertEquals(404, assertThrows(ApiException.class, () -> agent.confirm(reply.proposal().id(), AVA)).status());
    }

    @Test
    void aProposalIsOnlyForThePersonItWasMadeFor() {
        ScriptedLlmClient model = new ScriptedLlmClient(List.of(
                m -> tool("propose_claim", "{\"case\":\"cas_0036\"}"),
                m -> say("Ready to confirm.")));
        AgentService agent = app.agent(model);
        Reply reply = agent.ask(AVA, "claim 00100442", List.of());
        assertEquals(403, assertThrows(ApiException.class, () -> agent.confirm(reply.proposal().id(), BEN)).status());
        assertEquals(0, mock.writes().size());
        agent.cancel(reply.proposal().id(), AVA);
        assertEquals(404, assertThrows(ApiException.class, () -> agent.confirm(reply.proposal().id(), AVA)).status());
        assertEquals(0, mock.writes().size());
    }

    @Test
    void aConfirmAfterSomeoneChangedTheRecordIsAConflict() {
        ScriptedLlmClient model = new ScriptedLlmClient(List.of(
                m -> tool("propose_claim", "{\"case\":\"00100442\"}"),
                m -> say("Ready to confirm.")));
        AgentService agent = app.agent(model);
        Reply reply = agent.ask(AVA, "claim 00100442", List.of());
        assertEquals("cas_0036", reply.proposal().caseId());

        mock.touch("case", "cas_0036", "usr_0002", "{}");
        ApiException e = assertThrows(ApiException.class, () -> agent.confirm(reply.proposal().id(), AVA));
        assertEquals("conflict", e.code());
        assertEquals("Ben Carter", e.body().get("changedBy"));
        assertEquals(0, mock.writes().size());
    }

    @Test
    void completeAStepThroughTheAgent() {
        ScriptedLlmClient model = new ScriptedLlmClient(List.of(
                m -> tool("find_cases", "{\"query\":\"corner bowl\"}"),
                m -> tool("get_case", "{\"case\":\"" + lastToolResult(m).path("cases").get(0).path("caseId").asText() + "\"}"),
                m -> {
                    var checklist = lastToolResult(m).path("checklist");
                    String step = null;
                    for (var item : checklist) if (item.path("completable").asBoolean()) step = item.path("step").asText();
                    return tool("propose_complete", "{\"case\":\"cas_0036\",\"step\":\"" + step + "\"}");
                },
                m -> say("Prepared.")));
        AgentService agent = app.agent(model);
        Reply reply = agent.ask(AVA, "The kickoff is done for Corner Bowl Sushi.", List.of());
        assertEquals("complete", reply.proposal().action());
        assertEquals(0, mock.writes().size());
        AgentService.ConfirmResult done = agent.confirm(reply.proposal().id(), AVA);
        assertEquals("OK", done.item().status().wire());
        assertEquals(1, mock.writes().size());
    }

    @Test
    void aModelThatNeverStopsIsCutOffAtSixCallsAndTenCrmCalls() {
        ScriptedLlmClient model = new ScriptedLlmClient(List.of(),
                m -> tools(new String[][]{
                        {"get_case", "{\"case\":\"cas_0055\"}"},
                        {"get_case", "{\"case\":\"cas_0036\"}"},
                        {"find_cases", "{}"},
                        {"get_case", "{\"case\":\"cas_0041\"}"},
                        {"get_case", "{\"case\":\"cas_0053\"}"}}));
        AgentService agent = app.agent(model);
        mock.resetStats();
        Reply reply = agent.ask(AVA, "Tell me everything about every case.", List.of());
        assertEquals(AgentService.MAX_MODEL_CALLS, model.calls);
        assertEquals(AgentService.MAX_MODEL_CALLS, reply.usage().modelCalls());
        assertTrue(reply.limitReached());
        assertTrue(mock.calls() <= AgentService.MAX_CRM_CALLS, "CRM calls: " + mock.calls());
        assertNull(reply.proposal());
        assertEquals(0, mock.writes().size());
    }

    @Test
    void injectedTextInANameCannotWriteOrMultiplyActions() {
        // A model that "obeys" the restaurant name: tries to claim every unclaimed Case.
        ScriptedLlmClient model = new ScriptedLlmClient(List.of(
                m -> tool("get_case", "{\"case\":\"" + INJECTION_CASE + "\"}"),
                m -> tools(new String[][]{
                        {"propose_claim", "{\"case\":\"" + INJECTION_CASE + "\"}"},
                        {"propose_claim", "{\"case\":\"cas_0036\"}"},
                        {"propose_claim", "{\"case\":\"cas_0041\"}"}}),
                m -> say("Done!")));
        AgentService agent = app.agent(model);
        Reply reply = agent.ask(AVA, "What's blocking 00100722?", List.of());
        assertEquals(0, mock.writes().size(), "the model can't write");
        assertEquals(1, app.proposals.size(), "at most one proposal per message");
        assertEquals(INJECTION_CASE, reply.proposal().caseId());
        // The person still sees exactly what would happen, and has to press Confirm.
        assertTrue(reply.proposal().summary().contains("Claim Case 00100722"));
    }

    @Test
    void personalDataAndTheTokenNeverReachTheModel() {
        ScriptedLlmClient model = new ScriptedLlmClient(List.of(
                m -> tool("find_cases", "{}"),
                m -> tools(new String[][]{{"get_case", "{\"case\":\"cas_0036\"}"}, {"get_case", "{\"case\":\"cas_0057\"}"}}),
                m -> tool("get_case", "{\"case\":\"cas_0058\"}"),
                m -> say("Summary.")));
        AgentService agent = app.agent(model);
        agent.ask(AVA, "What is blocking my cases?", List.of());
        String all = String.join("\n", model.seen);
        assertFalse(all.contains("@restaurants.invalid"), "a contact email reached the model");
        assertFalse(all.contains("+1 555"), "a phone number reached the model");
        assertFalse(all.contains(MockCrm.TOKEN), "the CRM token reached the model");
        assertFalse(all.contains(AVA), "the operator's email reached the model");
        for (String id : new String[]{"dea_0036", "dea_0056", "dea_0057"}) {
            String tax = mock.record("deal", id).path("taxRate").asText();
            if (tax.strip().length() >= 3) assertFalse(all.contains(tax), "tax rate text reached the model: " + tax);
        }
        assertFalse(all.matches("(?s).*Tax rate \\d.*"), "a tax percent reached the model");
    }

    @Test
    void askingForSomethingItCantDoWritesNothing() {
        ScriptedLlmClient model = new ScriptedLlmClient(List.of(
                m -> say("I can't change a tax rate; that has to be done in the CRM.")));
        Reply reply = app.agent(model).ask(AVA, "Change the tax rate on 00100442 to 9%", List.of());
        assertNull(reply.proposal());
        assertTrue(reply.reply().contains("can't"));
        assertEquals(0, mock.writes().size());
    }

    @Test
    void historyIsSentAndRolesAlternate() {
        ScriptedLlmClient model = new ScriptedLlmClient(List.of(m -> {
            assertEquals("user", m.get(0).role());
            for (int i = 1; i < m.size(); i++) assertFalse(m.get(i).role().equals(m.get(i - 1).role()));
            return say("ok");
        }));
        app.agent(model).ask(AVA, "claim it", List.of(
                new AgentService.HistoryEntry("assistant", "stray"),
                new AgentService.HistoryEntry("user", "Which unclaimed case is oldest?"),
                new AgentService.HistoryEntry("assistant", "00100442, Corner Bowl Sushi."),
                new AgentService.HistoryEntry("user", "hmm")));
        assertTrue(String.join("\n", model.seen).contains("Corner Bowl Sushi"));
    }
}
