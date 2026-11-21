package com.onboardingdesk.support;

import com.onboardingdesk.agent.AgentService;
import com.onboardingdesk.agent.LlmClient;
import com.onboardingdesk.agent.ProposalStore;
import com.onboardingdesk.config.AppConfig;
import com.onboardingdesk.crm.CrmClient;
import com.onboardingdesk.service.ActivityLog;
import com.onboardingdesk.service.CaseService;
import com.onboardingdesk.service.OperatorService;
import com.onboardingdesk.service.WriteService;

import java.time.Clock;
import java.time.Duration;

/** The app's services wired by hand against a mock CRM, as AppConfig wires them in Spring. Fresh caches each time. */
public final class TestApp {
    public final Clock clock = AppConfig.clockFrom(MockCrm.NOW);
    public final CrmClient crm;
    public final OperatorService operators;
    public final CaseService cases;
    public final ActivityLog activity;
    public final WriteService writes;
    public final ProposalStore proposals;

    public TestApp(MockCrm mock) {
        crm = new CrmClient(mock.url(), MockCrm.TOKEN, Duration.ofSeconds(5));
        operators = new OperatorService(crm, clock);
        cases = new CaseService(crm, operators, clock);
        activity = new ActivityLog(clock);
        writes = new WriteService(crm, operators, cases, activity);
        proposals = new ProposalStore(clock);
    }

    public AgentService agent(LlmClient llm) {
        return new AgentService(llm, cases, operators, writes, proposals);
    }

    public static final String AVA = "ava.nguyen@onboarding-desk.test";
    public static final String BEN = "ben.carter@onboarding-desk.test";
    public static final String CHLOE = "chloe.zhang@onboarding-desk.test";
    public static final String IRIS_INACTIVE = "iris.moreau@onboarding-desk.test";
}
