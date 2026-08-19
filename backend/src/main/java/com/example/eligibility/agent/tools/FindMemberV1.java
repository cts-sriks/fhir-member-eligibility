package com.example.eligibility.agent.tools;

import com.example.eligibility.domain.EligibilityRepository;
import com.example.eligibility.domain.MemberSearch;
import com.example.eligibility.domain.model.FhirResourceType;
import com.example.eligibility.domain.model.Member;
import com.example.eligibility.domain.model.PersonName;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.ids.MemberId;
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
 * {@code find_member_v1} — resolve identifying criteria to candidate members (T077).
 *
 * <p>The first tool in every inquiry about a person: coverage lookups need a member identifier, and this
 * is what produces one.
 *
 * <h2>The three outcomes it must keep apart</h2>
 *
 * <p>One match, several matches, and no match are reported distinctly because collapsing any pair of them
 * produces a confident wrong answer. In particular {@code no_match} means <em>no such member exists in
 * this payer's records</em> — which is not "the member has no coverage", and the description says so in
 * as many words, because that is the confusion the model would otherwise make on its own.
 *
 * <p>Several matches is never resolved by the tool. Choosing among candidate people is a decision for a
 * human (FR-009), and a model that picks the first row will eventually attribute one person's coverage to
 * another.
 */
@Component
public class FindMemberV1 implements AgentTool {

  /** Verbatim from contracts/agent-tools.md. Asserted by ToolSchemaContractTest — do not paraphrase. */
  private static final String DESCRIPTION =
      "Find members matching identifying criteria. Call this first for any question about a specific"
          + " person, before asking about their coverage or benefits — coverage lookups require a member"
          + " identifier that this tool resolves. Requires either a member identifier, or a family name"
          + " together with a date of birth; a name alone is not sufficient to identify a member and will"
          + " be rejected. Returns zero, one, or several candidate matches, and reports these three cases"
          + " distinctly: exactly one match means the member is identified, several matches mean you must"
          + " ask the user which person they mean rather than choosing yourself, and zero matches means no"
          + " such member exists in this payer's records — which is not the same as the member having no"
          + " coverage. Returns identifying fields only; it returns no coverage, benefit, or clinical"
          + " information.";

  private final EligibilityRepository repository;
  private final ObjectMapper json;

  public FindMemberV1(EligibilityRepository repository, ObjectMapper json) {
    this.repository = repository;
    this.json = json;
  }

  @Override
  public String name() {
    return "find_member_v1";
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
    property(properties, "memberId", "string", "The payer-assigned member identifier, if the user supplied one.");
    property(properties, "familyName", "string", "The member's family name (surname).");
    property(properties, "givenName", "string", "The member's given name (first name), if known.");
    ObjectNode birthDate =
        property(
            properties,
            "birthDate",
            "string",
            "The member's date of birth as YYYY-MM-DD. Required when searching by name.");
    birthDate.put("format", "date");
    // No `required` array: the precondition is a disjunction (id, OR name AND birth date) that JSON
    // Schema states awkwardly and that must report *which* criteria are missing. Enforced in invoke().
    schema.put("additionalProperties", false);
    return schema;
  }

  @Override
  public ToolResult invoke(JsonNode input, RepPrincipal principal) {
    Optional<MemberId> memberId = text(input, "memberId").map(MemberId::new);
    Optional<String> familyName = text(input, "familyName");
    Optional<String> givenName = text(input, "givenName");

    Optional<LocalDate> birthDate;
    try {
      birthDate = text(input, "birthDate").map(LocalDate::parse);
    } catch (DateTimeParseException e) {
      // Returned as an error rather than treated as absent: silently dropping an unparseable date would
      // turn a name-plus-date search into a name-only one, which the precondition exists to refuse.
      return ToolResult.error("birthDate must be a calendar date in YYYY-MM-DD form");
    }

    MemberSearch criteria =
        new MemberSearch(
            memberId,
            familyName.map(f -> new PersonName(f, givenName.map(List::of).orElseGet(List::of))),
            birthDate,
            Optional.empty());

    // FR-008. Refused, not attempted: against a multi-million member population a surname-only match
    // returns a candidate list no representative can act on, having read that many records to build it.
    if (!criteria.isSufficient()) {
      ObjectNode payload = json.createObjectNode();
      payload.put("outcome", ToolOutcome.INSUFFICIENT_CRITERIA.wireValue());
      payload.putArray("members");
      ArrayNode missing = payload.putArray("missingCriteria");
      criteria.missingCriteria().forEach(missing::add);
      payload.putArray("references");
      return ToolResult.ok(payload.toString(), Set.of(), ToolOutcome.INSUFFICIENT_CRITERIA);
    }

    List<Member> candidates = repository.findMembers(criteria);
    Instant now = Instant.now();

    ToolOutcome outcome =
        switch (candidates.size()) {
          case 0 -> ToolOutcome.NO_MATCH;
          case 1 -> ToolOutcome.ONE_MATCH;
          default -> ToolOutcome.MULTIPLE_MATCHES;
        };

    ObjectNode payload = json.createObjectNode();
    payload.put("outcome", outcome.wireValue());
    ArrayNode members = payload.putArray("members");
    Set<SourceRecordRef> references = new LinkedHashSet<>();

    for (Member member : candidates) {
      // Minimum necessary (contracts Rule 2): identifying fields only, never a whole FHIR resource.
      ObjectNode node = members.addObject();
      node.put("memberId", member.memberId().map(MemberId::value).orElse(null));
      node.put("familyName", member.name().family());
      node.put("givenName", member.name().given().isEmpty() ? null : member.name().given().get(0));
      node.put("birthDate", member.birthDate().toString());
      node.put("gender", member.gender().name());
      node.put("subscriberId", member.subscriberId().map(MemberId::value).orElse(null));

      member
          .memberId()
          .ifPresent(
              id -> references.add(SourceRecordRef.of(FhirResourceType.PATIENT, "Patient/" + id.value(), now)));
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

  private static ObjectNode property(ObjectNode properties, String name, String type, String description) {
    ObjectNode node = properties.putObject(name);
    node.put("type", type);
    node.put("description", description);
    return node;
  }

  /** A present, non-blank string field. Blank is treated as absent — the model sometimes sends "". */
  private static Optional<String> text(JsonNode input, String field) {
    JsonNode node = input.get(field);
    if (node == null || node.isNull() || !node.isTextual()) {
      return Optional.empty();
    }
    String value = node.asText().trim();
    return value.isEmpty() ? Optional.empty() : Optional.of(value);
  }
}
