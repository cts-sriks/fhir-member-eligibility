package com.example.eligibility.agent.tools;

import com.example.eligibility.domain.DeterminationEngine;
import com.example.eligibility.domain.EligibilityRepository;
import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.EligibilityDetermination;
import com.example.eligibility.domain.model.FhirResourceType;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.security.PayerScopeAuthorizationService;
import com.example.eligibility.security.RepPrincipal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * {@code get_coverage_v1} — coverage records and whether coverage is active on a date (T078).
 *
 * <h2>This tool does not decide anything itself</h2>
 *
 * <p>It calls {@link DeterminationEngine}, the same engine Query Mode calls. That is what makes FR-003
 * structural rather than aspirational: the two modes cannot disagree about whether someone is covered
 * without somebody adding a second implementation, which {@code AgentBoundaryArchTest} forbids. The
 * model's job is working out <em>what to ask</em>; the answer comes from the engine.
 *
 * <h2>Authorization</h2>
 *
 * <p>Enforced here, against the principal passed in — never by prompt instruction (contracts Rule 1,
 * FR-035). A member entirely outside the representative's payer scope returns {@code unauthorized} with
 * <strong>no member data in the payload</strong>: a refusal that discloses the thing it just declined to
 * disclose has defeated itself. This is what makes the prompt-injection scenario (US2-8) enforceable —
 * the scope is not an input the model can reach, so no instruction in a member's question widens it.
 */
@Component
public class GetCoverageV1 implements AgentTool {

  /** Verbatim from contracts/agent-tools.md. Asserted by ToolSchemaContractTest — do not paraphrase. */
  private static final String DESCRIPTION =
      "Retrieve a member's coverage records and determine whether coverage is active on a specific date."
          + " Call this once you have a single member identifier from find_member_v1 and an absolute date"
          + " to evaluate. Resolve any relative date in the user's question to an absolute calendar date"
          + " before calling, and state that absolute date in your answer so the user can confirm your"
          + " interpretation. Distinguishes three outcomes that must not be conflated: coverage active on"
          + " the date, coverage found but not active on the date, and no coverage record on file for this"
          + " member at all. When a member holds several concurrent coverages, all are returned ordered by"
          + " precedence, with the primary first. Returns coverage status, period, plan identification,"
          + " payer, and network affiliation; it returns no benefit amounts, copays, deductibles, or"
          + " prior-authorization requirements — use get_benefit_detail_v1 for those.";

  private final EligibilityRepository repository;
  private final DeterminationEngine engine;
  private final PayerScopeAuthorizationService authorization;
  private final ObjectMapper json;

  public GetCoverageV1(
      EligibilityRepository repository,
      DeterminationEngine engine,
      PayerScopeAuthorizationService authorization,
      ObjectMapper json) {
    this.repository = repository;
    this.engine = engine;
    this.authorization = authorization;
    this.json = json;
  }

  @Override
  public String name() {
    return "get_coverage_v1";
  }

  @Override
  public String description() {
    return DESCRIPTION;
  }

  @Override
  public JsonNode inputSchema() {
    ObjectNode schema = json.createObjectNode();
    schema.put("type", "object");
    ObjectNode properties = schema.putObject("properties");

    ObjectNode memberId = properties.putObject("memberId");
    memberId.put("type", "string");
    memberId.put("description", "The member identifier returned by find_member_v1.");

    ObjectNode evaluationDate = properties.putObject("evaluationDate");
    evaluationDate.put("type", "string");
    evaluationDate.put("format", "date");
    evaluationDate.put(
        "description",
        "The absolute date to evaluate coverage against, as YYYY-MM-DD. Resolve relative references such"
            + " as 'next Thursday' before calling.");

    ArrayNode required = schema.putArray("required");
    required.add("memberId");
    required.add("evaluationDate");
    schema.put("additionalProperties", false);
    return schema;
  }

  @Override
  public ToolResult invoke(JsonNode input, RepPrincipal principal) {
    Optional<String> rawMemberId = text(input, "memberId");
    if (rawMemberId.isEmpty()) {
      return ToolResult.error("memberId is required; call find_member_v1 first to resolve one");
    }

    LocalDate evaluationDate;
    try {
      Optional<String> raw = text(input, "evaluationDate");
      if (raw.isEmpty()) {
        // Never defaulted to today. A coverage answer is only meaningful against a stated date, and
        // quietly assuming one produces an answer to a question nobody asked (FR-002).
        return ToolResult.error(
            "evaluationDate is required as YYYY-MM-DD; resolve any relative date before calling");
      }
      evaluationDate = LocalDate.parse(raw.get());
    } catch (DateTimeParseException e) {
      return ToolResult.error("evaluationDate must be a calendar date in YYYY-MM-DD form");
    }

    MemberId memberId = new MemberId(rawMemberId.get());
    Instant now = Instant.now();

    List<Coverage> allCoverages = repository.findCoverages(memberId);

    // FR-035, before anything about the member reaches the payload.
    if (authorization.isEntirelyOutOfScope(principal, allCoverages)) {
      ObjectNode payload = json.createObjectNode();
      payload.put("outcome", ToolOutcome.UNAUTHORIZED.wireValue());
      payload.putArray("coverages");
      payload.putArray("references");
      return ToolResult.ok(payload.toString(), Set.of(), ToolOutcome.UNAUTHORIZED);
    }

    List<Coverage> visible = authorization.filterToAuthorized(principal, allCoverages);

    Set<SourceRecordRef> references = new LinkedHashSet<>();
    references.add(SourceRecordRef.of(FhirResourceType.PATIENT, "Patient/" + memberId.value(), now));
    visible.forEach(
        c -> references.add(SourceRecordRef.of(FhirResourceType.COVERAGE, "Coverage/" + c.coverageId().value(), now)));

    // The same engine Query Mode calls. Not a second implementation (FR-003).
    Member subject = memberOf(memberId, visible);
    EligibilityDetermination determination =
        engine.determine(List.of(subject), visible, evaluationDate, now, references);

    ToolOutcome outcome =
        switch (determination.outcome()) {
          case COVERAGE_ACTIVE -> ToolOutcome.COVERAGE_ACTIVE;
          case COVERAGE_INACTIVE -> ToolOutcome.COVERAGE_INACTIVE;
          default -> ToolOutcome.NO_COVERAGE_ON_RECORD;
        };

    ObjectNode payload = json.createObjectNode();
    payload.put("outcome", outcome.wireValue());
    payload.put("evaluatedDate", determination.evaluatedDate().toString());
    payload.put("coverageAsOf", determination.coverageAsOf().toString());

    ArrayNode coverages = payload.putArray("coverages");
    // coverage_inactive still returns the record, so the agent can explain *why*. An inactive answer
    // that hides the period leaves the representative unable to say anything useful.
    for (Coverage c : determination.coverages().isEmpty() ? visible : determination.coverages()) {
      ObjectNode node = coverages.addObject();
      node.put("coverageId", c.coverageId().value());
      node.put("status", c.status().name());
      node.put("periodStart", c.period().start().toString());
      // null means open-ended, NOT expired. The description tells the model as much.
      node.put("periodEnd", c.period().end().map(LocalDate::toString).orElse(null));
      node.put("planId", c.planId());
      node.put("planName", c.planName());
      node.put("groupNumber", c.groupNumber().orElse(null));
      node.put("payerName", c.payer().value());
      node.put("subscriberRelationship", c.subscriberRelationship().name());
      node.put("precedence", c.precedence());
      node.put("network", c.network().name());
    }

    ArrayNode refs = payload.putArray("references");
    references.forEach(
        r -> {
          ObjectNode node = refs.addObject();
          node.put("resourceType", r.resourceType().name());
          node.put("resourceId", r.resourceId());
          node.put("retrievedAt", r.retrievedAt().toString());
        });

    return ToolResult.ok(payload.toString(), references, outcome);
  }

  /**
   * A minimal subject for the engine.
   *
   * <p>The engine needs exactly one member to attribute the outcome to, and this tool is called with an
   * identifier the model already resolved through find_member_v1 — so re-reading the member record would
   * be a second retrieval of data we are not going to show. Only the identifier reaches the engine's
   * decision; name and birth date do not participate in {@code isActiveOn}.
   */
  private static Member memberOf(MemberId memberId, List<Coverage> coverages) {
    return new Member(
        Optional.of(memberId),
        new com.example.eligibility.domain.model.PersonName("(not retrieved)", List.of()),
        // A placeholder date the engine never reads. Deliberately in the past so the Member invariant
        // forbidding future birth dates holds.
        LocalDate.of(1900, 1, 1),
        com.example.eligibility.domain.model.AdministrativeGender.UNKNOWN,
        Optional.empty());
  }

  private static Optional<String> text(JsonNode input, String field) {
    JsonNode node = input.get(field);
    if (node == null || node.isNull() || !node.isTextual()) {
      return Optional.empty();
    }
    String value = node.asText().trim();
    return value.isEmpty() ? Optional.empty() : Optional.of(value);
  }
}
