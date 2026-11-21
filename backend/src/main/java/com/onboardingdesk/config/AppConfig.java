package com.onboardingdesk.config;

import com.onboardingdesk.agent.AgentService;
import com.onboardingdesk.agent.AnthropicLlmClient;
import com.onboardingdesk.agent.LlmClient;
import com.onboardingdesk.agent.ProposalStore;
import com.onboardingdesk.crm.CrmClient;
import com.onboardingdesk.service.ActivityLog;
import com.onboardingdesk.service.CaseService;
import com.onboardingdesk.service.OperatorService;
import com.onboardingdesk.service.WriteService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Plain constructor wiring: every service is an ordinary class, so tests build them without Spring.
 * Reads PORT (application.properties), CRM_BASE_URL, CRM_TOKEN, APP_NOW, and the agent's ANTHROPIC_API_KEY / AGENT_MODEL.
 */
@Configuration
public class AppConfig {
    private static final Logger log = LoggerFactory.getLogger(AppConfig.class);

    /** "Now" for the whole app: APP_NOW when set (then moving forward from it), else the real time. Never the machine's zone. */
    @Bean
    public Clock clock(@Value("${APP_NOW:}") String appNow) {
        return clockFrom(appNow);
    }

    public static Clock clockFrom(String appNow) {
        if (appNow == null || appNow.isBlank()) return Clock.systemUTC();
        Instant start = Instant.parse(appNow.strip());
        log.info("APP_NOW set: the app's clock starts at {}", start);
        return Clock.offset(Clock.systemUTC(), Duration.between(Instant.now(), start));
    }

    @Bean
    public CrmClient crmClient(@Value("${CRM_BASE_URL:http://127.0.0.1:4010}") String baseUrl,
                               @Value("${CRM_TOKEN:}") String token) {
        if (token.isBlank()) log.warn("CRM_TOKEN is not set: every CRM call will be refused");
        log.info("CRM at {}", baseUrl);
        return new CrmClient(baseUrl, token, Duration.ofSeconds(10));
    }

    @Bean
    public OperatorService operatorService(CrmClient crm, Clock clock) {
        return new OperatorService(crm, clock);
    }

    @Bean
    public CaseService caseService(CrmClient crm, OperatorService operators, Clock clock) {
        return new CaseService(crm, operators, clock);
    }

    @Bean
    public ActivityLog activityLog(Clock clock) {
        return new ActivityLog(clock);
    }

    @Bean
    public WriteService writeService(CrmClient crm, OperatorService operators, CaseService cases, ActivityLog activity) {
        return new WriteService(crm, operators, cases, activity);
    }

    @Bean
    public LlmClient llmClient(@Value("${ANTHROPIC_API_KEY:}") String key,
                               @Value("${AGENT_MODEL:claude-haiku-4-5}") String model,
                               @Value("${ANTHROPIC_BASE_URL:}") String baseUrl) {
        if (key.isBlank()) {
            log.info("ANTHROPIC_API_KEY not set: the agent is unavailable, everything else works");
            return LlmClient.NONE;
        }
        log.info("agent model {}", model);
        return new AnthropicLlmClient(key, model, baseUrl);
    }

    @Bean
    public ProposalStore proposalStore(Clock clock) {
        return new ProposalStore(clock);
    }

    @Bean
    public AgentService agentService(LlmClient llm, CaseService cases, OperatorService operators, WriteService writes,
                                     ProposalStore proposals) {
        return new AgentService(llm, cases, operators, writes, proposals);
    }
}
