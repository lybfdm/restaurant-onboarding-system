package com.onboardingdesk.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.onboardingdesk.checklist.ChecklistItem;
import com.onboardingdesk.checklist.ChecklistRules;
import com.onboardingdesk.checklist.Status;
import com.onboardingdesk.checklist.Step;
import com.onboardingdesk.crm.CrmModels;
import com.onboardingdesk.crm.CrmModels.User;
import com.onboardingdesk.service.CaseService;
import com.onboardingdesk.service.Dtos.CaseListItem;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The four tools the model may call. They read through the same services as the API (same checklist rules, same
 * budget-aware CRM client). The two "propose" tools write nothing: they store a proposal the person must confirm.
 *
 * <p>What the model sees: Case ids and numbers, restaurant names (marked as untrusted text), owners' names, ages,
 * counts and checklist statuses. What it never sees: contacts' emails or phones, the Deal's tax rate text, the CRM
 * token, the operator's email.
 */
public class AgentTools {
    static final int MAX_RESULTS = 10;
    private static final Pattern CASE_ID = Pattern.compile("cas_[A-Za-z0-9_-]+");
    private static final Pattern DIGITS = Pattern.compile("\\d{3,12}");

    private final CaseService cases;
    private final ProposalStore proposals;
    private final ObjectMapper json = new ObjectMapper();

    public AgentTools(CaseService cases, ProposalStore proposals) {
        this.cases = cases;
        this.proposals = proposals;
    }

    /** State for one message: who is asking, the case list once read, and the one proposal it may make. */
    static final class Turn {
        final User operator;
        final String operatorEmail;
        List<CaseListItem> openCases;
        Proposal proposal;

        Turn(User operator, String operatorEmail) {
            this.operator = operator;
            this.operatorEmail = operatorEmail;
        }
    }

    /** A tool's answer to the model. error=true tells the model the call didn't work. */
    record Result(String content, boolean error) {
    }

    List<LlmClient.ToolSpec> specs() {
        return List.of(
                spec("find_cases", "List open onboarding Cases, oldest first. Optionally filter by restaurant name or "
                                + "Case number, by unclaimed/mine, and sort. Returns at most 10 plus the total that matched.",
                        """
                        {"type":"object","properties":{
                          "query":{"type":"string","description":"Part of a restaurant name or a Case number"},
                          "filter":{"type":"string","enum":["all","unclaimed","mine"]},
                          "sort":{"type":"string","enum":["oldest","newest"]}
                        }}"""),
                spec("get_case", "The checklist of one Case: what is done and what is blocking it.",
                        """
                        {"type":"object","required":["case"],"properties":{
                          "case":{"type":"string","description":"The Case id (cas_...) or the Case number"}}}"""),
                spec("propose_claim", "Propose that the person claims a Case. Writes nothing: the person sees the "
                                + "proposal and must press Confirm.",
                        """
                        {"type":"object","required":["case"],"properties":{
                          "case":{"type":"string","description":"The Case id (cas_...) or the Case number"}}}"""),
                spec("propose_complete", "Propose marking a checklist step's task Completed. Writes nothing: the "
                                + "person sees the proposal and must press Confirm.",
                        """
                        {"type":"object","required":["case","step"],"properties":{
                          "case":{"type":"string","description":"The Case id (cas_...) or the Case number"},
                          "step":{"type":"string","enum":["equipment_ordered","kickoff_held","online_ordering"]}}}"""));
    }

    Result run(String name, JsonNode input, Turn turn) {
        return switch (name) {
            case "find_cases" -> findCases(input, turn);
            case "get_case" -> getCase(input, turn);
            case "propose_claim" -> proposeClaim(input, turn);
            case "propose_complete" -> proposeComplete(input, turn);
            default -> new Result("No tool is called " + name + ".", true);
        };
    }

    // ---------------------------------------------------------------- tools

    private Result findCases(JsonNode input, Turn turn) {
        String query = text(input, "query").toLowerCase(Locale.ROOT).strip();
        String filter = text(input, "filter");
        boolean newest = "newest".equals(text(input, "sort"));

        List<CaseListItem> matches = new ArrayList<>(openCases(turn));
        if ("unclaimed".equals(filter)) matches.removeIf(c -> !c.owner().isQueue());
        if ("mine".equals(filter)) matches.removeIf(c -> !turn.operator.id().equals(c.owner().id()));
        if (!query.isEmpty()) matches.removeIf(c -> !matchesQuery(c, query));
        Comparator<CaseListItem> byAge = Comparator.comparingInt(CaseListItem::ageDays);
        matches.sort(newest ? byAge : byAge.reversed());

        ObjectNode out = json.createObjectNode();
        out.put("totalMatches", matches.size());
        ArrayNode list = out.putArray("cases");
        matches.stream().limit(MAX_RESULTS).forEach(c -> list.addObject()
                .put("caseId", c.id())
                .put("number", c.number())
                .put("restaurantName", untrusted(c.restaurantName()))
                .put("owner", c.owner().isQueue() ? "unclaimed" : c.owner().name())
                .put("ownedByYou", turn.operator.id().equals(c.owner().id()))
                .put("ageDays", c.ageDays())
                .put("openTasks", c.openTaskCount()));
        return ok(out);
    }

    private Result getCase(JsonNode input, Turn turn) {
        String caseId = resolve(text(input, "case"), turn);
        if (caseId == null) return notFound(input);
        var detail = cases.detail(caseId);
        ObjectNode out = json.createObjectNode();
        out.put("caseId", detail.id()).put("number", detail.number())
                .put("restaurantName", untrusted(detail.restaurantName()))
                .put("owner", detail.owner().isQueue() ? "unclaimed" : detail.owner().name())
                .put("ownedByYou", turn.operator.id().equals(detail.owner().id()))
                .put("ageDays", detail.ageDays());
        ArrayNode items = out.putArray("checklist");
        for (ChecklistItem i : detail.checklist()) {
            ObjectNode n = items.addObject().put("step", i.key()).put("status", i.status().wire())
                    .put("message", modelSafeMessage(i));
            if (i.overdueDays() != null) n.put("overdueDays", i.overdueDays());
            if (i.completable()) n.put("completable", true);
        }
        ArrayNode missing = out.putArray("couldNotLoad");
        detail.unavailable().forEach(missing::add);
        return ok(out);
    }

    private Result proposeClaim(JsonNode input, Turn turn) {
        if (turn.proposal != null) return onlyOne();
        String caseId = resolve(text(input, "case"), turn);
        if (caseId == null) return notFound(input);
        CrmModels.Case kase = cases.getCase(caseId);
        String name = restaurantOf(kase);
        if (kase.closed()) return new Result("Case " + kase.number() + " is closed; it can't be claimed.", true);
        if (kase.owner() != null && turn.operator.id().equals(kase.owner().id())) {
            return new Result("Case " + kase.number() + " is already yours. Nothing to do.", false);
        }
        if (kase.owner() != null && !kase.owner().isQueue()) {
            return new Result("Case " + kase.number() + " is already claimed by " + kase.owner().name()
                    + ". The person can't claim it from here.", true);
        }
        String summary = "Claim Case " + kase.number() + ", " + name + "?";
        turn.proposal = proposals.add(turn.operatorEmail, "claim", kase.id(), kase.number(), name, null, kase.version(), summary);
        return proposed(turn.proposal);
    }

    private Result proposeComplete(JsonNode input, Turn turn) {
        if (turn.proposal != null) return onlyOne();
        Step step = Step.byKey(text(input, "step")).filter(Step::taskBacked).orElse(null);
        if (step == null) return new Result("step must be equipment_ordered, kickoff_held or online_ordering.", true);
        String caseId = resolve(text(input, "case"), turn);
        if (caseId == null) return notFound(input);

        CaseService.CaseData data = cases.load(caseId);
        ChecklistItem item = ChecklistRules.evaluate(step, data.inputs(cases.today()));
        String number = data.kase().number();
        if (!item.completable() || item.task() == null) {
            return new Result("Step " + step.key() + " on Case " + number + " can't be completed: it is "
                    + item.status().wire() + " (" + modelSafeMessage(item) + ").", true);
        }
        String name = restaurantOf(data.kase());
        String summary = "Mark \"" + step.subjects().get(0) + "\" completed on Case " + number + ", " + name + "?";
        turn.proposal = proposals.add(turn.operatorEmail, "complete", data.kase().id(), number, name, step.key(),
                item.task().version(), summary);
        return proposed(turn.proposal);
    }

    // ---------------------------------------------------------------- helpers

    private List<CaseListItem> openCases(Turn turn) {
        if (turn.openCases == null) turn.openCases = cases.listOpen("all", null);
        return turn.openCases;
    }

    /** A Case id as given, or the open Case whose number matches (leading zeros optional). Null when none does. */
    private String resolve(String ref, Turn turn) {
        String r = ref == null ? "" : ref.strip();
        if (CASE_ID.matcher(r).matches()) return r;
        if (DIGITS.matcher(r).matches()) {
            String bare = r.replaceFirst("^0+", "");
            return openCases(turn).stream()
                    .filter(c -> c.number() != null && c.number().replaceFirst("^0+", "").equals(bare))
                    .map(CaseListItem::id).findFirst().orElse(null);
        }
        return null;
    }

    private static boolean matchesQuery(CaseListItem c, String query) {
        String name = c.restaurantName() == null ? "" : c.restaurantName().toLowerCase(Locale.ROOT);
        if (name.contains(query)) return true;
        if (c.number() != null && DIGITS.matcher(query).matches()
                && c.number().replaceFirst("^0+", "").equals(query.replaceFirst("^0+", ""))) return true;
        String[] words = query.split("\\s+");
        for (String w : words) {
            if (!name.contains(w)) return false;
        }
        return words.length > 0;
    }

    /** The tax-rate message holds a figure derived from the deal's text; the model only gets the verdict. */
    static String modelSafeMessage(ChecklistItem i) {
        if (Step.TAX_RATE.key().equals(i.key())) {
            if (i.status() == Status.OK) return "Tax rate looks valid";
            if (i.status() == Status.WARN) return "Tax rate needs review";
        }
        return i.message();
    }

    /** Names are typed by people; mark them so the model reads them as data, and keep them short. */
    static String untrusted(String s) {
        if (s == null) return "";
        String clean = s.replaceAll("\\p{Cntrl}", " ").strip();
        if (clean.length() > 120) clean = clean.substring(0, 120) + "…";
        return clean;
    }

    private static String restaurantOf(CrmModels.Case kase) {
        return kase.account() == null || kase.account().name() == null ? "(no restaurant)" : untrusted(kase.account().name());
    }

    private Result proposed(Proposal p) {
        ObjectNode out = json.createObjectNode();
        out.put("proposed", p.summary());
        out.put("note", "Nothing has been written. The person now sees this with Confirm and Cancel buttons.");
        return ok(out);
    }

    private static Result onlyOne() {
        return new Result("Only one action can be proposed per message. Tell the person to confirm this one, then ask for the next.", true);
    }

    private static Result notFound(JsonNode input) {
        return new Result("No open Case matches \"" + untrusted(text(input, "case"))
                + "\". Use find_cases with a restaurant name, then pass its caseId.", true);
    }

    private static String text(JsonNode input, String field) {
        JsonNode v = input == null ? null : input.get(field);
        return v == null || v.isNull() ? "" : v.asText("");
    }

    private Result ok(JsonNode node) {
        return new Result(node.toString(), false);
    }

    private LlmClient.ToolSpec spec(String name, String description, String schema) {
        try {
            return new LlmClient.ToolSpec(name, description, json.readTree(schema));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
