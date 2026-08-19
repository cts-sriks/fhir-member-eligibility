package com.example.eligibility.agent.tools;

import com.example.eligibility.domain.BenefitLookupResult;
import com.example.eligibility.domain.EligibilityRepository;
import com.example.eligibility.domain.model.Accumulator;
import com.example.eligibility.domain.model.Benefit;
import com.example.eligibility.domain.model.Coverage;
import com.example.eligibility.domain.model.MonetaryAmount;
import com.example.eligibility.domain.model.Service;
import com.example.eligibility.domain.model.ServiceCode;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.ids.CoverageId;
import com.example.eligibility.domain.model.ids.MemberId;
import com.example.eligibility.security.PayerScopeAuthorizationService;
import com.example.eligibility.security.RepPrincipal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * {@code get_benefit_detail_v1} — what a plan pays for one service under one coverage (T122).
 *
 * <h2>The one permitted computation lives here</h2>
 *
 * <p>{@code remaining} is the only derived value anywhere in this feature, and the contract is explicit
 * that it is computed <strong>by the tool, not by the model</strong>. That placement is the point: a
 * model asked to subtract two amounts will do it whether or not both are present, and will do it across
 * currencies. {@link Accumulator#remaining()} refuses in both cases and returns an unavailable amount
 * instead. The model never sees an invitation to arithmetic — it sees a field that is either a figure or
 * explicitly absent.
 *
 * <p>All three of {@code allowed}, {@code used} and {@code remaining} are always emitted together. A
 * derived figure shown alone is indistinguishable from a recorded one, and that condition is what makes
 * the derivation permissible at all (FR-024).
 *
 * <h2>Three answers this tool keeps apart</h2>
 *
 * <ul>
 *   <li>{@code benefit_found} — terms retrieved.
 *   <li>{@code not_covered} — the plan excludes this service. A definite answer.
 *   <li>{@code detail_unavailable} — no benefit line exists. An absence of information, and the one most
 *       easily relayed to a member as a "no" (FR-025).
 * </ul>
 */
@Component
public class GetBenefitDetailV1 implements AgentTool {

  /** Verbatim from contracts/agent-tools.md. Asserted by ToolSchemaContractTest — do not paraphrase. */
  private static final String DESCRIPTION =
      "Retrieve what a plan pays for one specific service under one coverage: copay, coinsurance rate,"
          + " deductible and out-of-pocket accumulator balances, and whether prior authorization is"
          + " required. Call this only when the user asks what a service will cost or whether it needs"
          + " authorization, and only after get_coverage_v1 has confirmed which coverage applies. Every"
          + " monetary amount is returned either as a recorded value or as explicitly unavailable; an"
          + " unavailable amount means the source has no figure for it and must never be reported as zero"
          + " or free. Accumulator balances carry their own as-of date, separate from the coverage as-of"
          + " date, because balances lag real time — report that date alongside any balance you quote."
          + " Amounts apply to the network stated in the response, and in-network and out-of-network"
          + " amounts must not be presented interchangeably. A service the plan does not cover is reported"
          + " distinctly from a service whose benefit detail is simply unavailable. Do not add, subtract,"
          + " or otherwise combine any amounts returned here into a total the user might owe.";

  private static final String DEFAULT_CODE_SYSTEM = "http://www.ama-assn.org/go/cpt";

  private final EligibilityRepository repository;
  private final PayerScopeAuthorizationService authorization;
  private final ObjectMapper json;

  public GetBenefitDetailV1(
      EligibilityRepository repository, PayerScopeAuthorizationService authorization, ObjectMapper json) {
    this.repository = repository;
    this.authorization = authorization;
    this.json = json;
  }

  @Override
  public String name() {
    return "get_benefit_detail_v1";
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

    property(properties, "memberId", "string", "The member identifier returned by find_member_v1.");
    property(
        properties,
        "coverageId",
        "string",
        "The coverage identifier returned by get_coverage_v1, identifying which plan's benefits to quote.");
    property(
        properties,
        "serviceCodeSystem",
        "string",
        "The coding system for the service, for example the CPT system URI.");
    property(properties, "serviceCode", "string", "The procedure or service type code to price.");
    ObjectNode evaluationDate =
        property(
            properties,
            "evaluationDate",
            "string",
            "The absolute service date as YYYY-MM-DD. Accumulator balances are scoped to the plan year"
                + " containing this date.");
    evaluationDate.put("format", "date");

    ArrayNode required = schema.putArray("required");
    required.add("memberId");
    required.add("coverageId");
    required.add("serviceCode");
    required.add("evaluationDate");
    schema.put("additionalProperties", false);
    return schema;
  }

  @Override
  public ToolResult invoke(JsonNode input, RepPrincipal principal) {
    Optional<String> rawMemberId = text(input, "memberId");
    Optional<String> rawCoverageId = text(input, "coverageId");
    Optional<String> rawServiceCode = text(input, "serviceCode");

    if (rawMemberId.isEmpty() || rawCoverageId.isEmpty() || rawServiceCode.isEmpty()) {
      return ToolResult.error(
          "memberId, coverageId and serviceCode are all required; resolve them with find_member_v1 and"
              + " get_coverage_v1 first");
    }

    LocalDate evaluationDate;
    try {
      Optional<String> raw = text(input, "evaluationDate");
      if (raw.isEmpty()) {
        // Never defaulted to today: accumulator balances are scoped to the plan year containing this
        // date, so guessing it can quote last year's remaining deductible against a January service.
        return ToolResult.error("evaluationDate is required as YYYY-MM-DD");
      }
      evaluationDate = LocalDate.parse(raw.get());
    } catch (DateTimeParseException e) {
      return ToolResult.error("evaluationDate must be a calendar date in YYYY-MM-DD form");
    }

    MemberId memberId = new MemberId(rawMemberId.get());
    CoverageId coverageId = new CoverageId(rawCoverageId.get());

    // Authorization before anything about the member reaches the payload (FR-035). Scoped to the
    // *specific* coverage: a representative authorized for one of a member's payers must not be quoted
    // the other payer's benefits just because the member is partly in scope.
    List<Coverage> coverages = repository.findCoverages(memberId);
    List<Coverage> visible = authorization.filterToAuthorized(principal, coverages);
    boolean coverageInScope = visible.stream().anyMatch(c -> c.coverageId().equals(coverageId));

    if (!coverageInScope) {
      ObjectNode payload = json.createObjectNode();
      payload.put("outcome", ToolOutcome.UNAUTHORIZED.wireValue());
      payload.putArray("accumulators");
      payload.putArray("references");
      return ToolResult.ok(payload.toString(), Set.of(), ToolOutcome.UNAUTHORIZED);
    }

    Service service =
        new Service(
            new ServiceCode(text(input, "serviceCodeSystem").orElse(DEFAULT_CODE_SYSTEM), rawServiceCode.get()),
            Optional.empty());

    BenefitLookupResult lookup = repository.findBenefitDetail(memberId, coverageId, service, evaluationDate);

    ToolOutcome outcome =
        switch (lookup.kind()) {
          case FOUND -> ToolOutcome.BENEFIT_FOUND;
          case NOT_COVERED -> ToolOutcome.NOT_COVERED;
          case UNAVAILABLE -> ToolOutcome.DETAIL_UNAVAILABLE;
        };

    ObjectNode payload = json.createObjectNode();
    payload.put("outcome", outcome.wireValue());
    payload.put("coverageId", coverageId.value());

    ObjectNode serviceNode = payload.putObject("service");
    serviceNode.put("system", service.code().system());
    serviceNode.put("code", service.code().code());
    serviceNode.put("display", lookup.benefit().flatMap(b -> b.service().display()).orElse(null));

    if (lookup.kind() == BenefitLookupResult.Kind.UNAVAILABLE) {
      // Nothing else to say, and nothing to cite. Deliberately not padded with null fields that could
      // read as "we looked and the answer is nothing".
      payload.putArray("accumulators");
      payload.putArray("references");
      return ToolResult.ok(payload.toString(), Set.of(), outcome);
    }

    Benefit benefit = lookup.benefit().orElseThrow();
    payload.put("network", benefit.network().name());
    payload.set("copay", money(benefit.copay()));
    payload.put(
        "coinsuranceRatePercent",
        benefit.coinsuranceRate().map(p -> p.value().stripTrailingZeros().toPlainString()).orElse(null));
    payload.put("priorAuthorizationRequired", benefit.priorAuthorizationRequired().name());
    payload.put("benefitAsOf", benefit.asOf().toString());

    // Filtered to the plan year containing the service date (FR-027). Balances do not carry forward, and
    // showing this year's remaining deductible against next year's date understates what the member owes.
    List<Accumulator> applicable =
        lookup.accumulators().stream().filter(a -> a.appliesTo(evaluationDate)).toList();

    ArrayNode accumulators = payload.putArray("accumulators");
    for (Accumulator accumulator : applicable) {
      ObjectNode node = accumulators.addObject();
      node.put("type", accumulator.type().name());
      node.put("scope", accumulator.scope().name());
      node.put("planYearStart", accumulator.planYear().start().toString());
      node.put("planYearEnd", accumulator.planYear().end().toString());
      // All three together, always. The derivation is permitted only on that condition.
      node.set("allowed", money(accumulator.allowed()));
      node.set("used", money(accumulator.used()));
      node.set("remaining", money(accumulator.remaining()));
      // Separate from benefitAsOf: balances are computed overnight and lag the terms (FR-023).
      node.put("asOf", accumulator.asOf().toString());
    }

    planYearNote(applicable, evaluationDate).ifPresent(note -> payload.put("planYearNote", note));

    ArrayNode refs = payload.putArray("references");
    for (SourceRecordRef ref : lookup.references()) {
      ObjectNode node = refs.addObject();
      node.put("resourceType", ref.resourceType().name());
      node.put("resourceId", ref.resourceId());
      node.put("retrievedAt", ref.retrievedAt().toString());
    }

    return ToolResult.ok(payload.toString(), lookup.references(), outcome);
  }

  /**
   * A money value on the wire.
   *
   * <p>{@code available: false} rather than a null or a missing field. A client — or a model — reading an
   * absent field will render it as blank or as zero, and "this service is free" is the single most costly
   * thing this feature can say wrongly (FR-024).
   */
  private ObjectNode money(MonetaryAmount amount) {
    ObjectNode node = json.createObjectNode();
    if (!amount.isAvailable()) {
      node.put("available", false);
      return node;
    }
    node.put("available", true);
    // A decimal string, not a JSON number: a float round-trip silently corrupts a currency value.
    node.put("amount", amount.amount().orElseThrow().toPlainString());
    node.put("currency", amount.currency().orElseThrow().getCurrencyCode());
    node.put("provenance", amount.provenance().name());
    return node;
  }

  /**
   * The FR-027 warning, present only when the service date is in a plan year that has not started yet.
   *
   * <p>The scenario it addresses: a member calls in December about a January procedure. Their deductible
   * is nearly met <em>this</em> year, so quoting a balance without saying it resets tells them they owe
   * almost nothing when in fact they owe the full amount. Nothing errors; they find out from the bill.
   */
  private static Optional<String> planYearNote(List<Accumulator> accumulators, LocalDate evaluationDate) {
    if (accumulators.isEmpty()) {
      return Optional.empty();
    }
    LocalDate planYearStart = accumulators.get(0).planYear().start();
    // Compared against today, not against the evaluation date: the question is whether the balances being
    // quoted belong to a year the member has not entered yet.
    if (!planYearStart.isAfter(LocalDate.now())) {
      return Optional.empty();
    }
    return Optional.of(
        "Accumulator balances reset on " + planYearStart + " and are not carried forward.");
  }

  private static ObjectNode property(ObjectNode properties, String name, String type, String description) {
    ObjectNode node = properties.putObject(name);
    node.put("type", type);
    node.put("description", description);
    return node;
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
