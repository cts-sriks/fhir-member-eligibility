package com.example.eligibility.fhir;

import ca.uhn.fhir.rest.client.api.IGenericClient;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.hl7.fhir.r4.model.CapabilityStatement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Asserts at startup that the FHIR server can actually serve this feature (T034).
 *
 * <p>The alternative is discovering a missing search parameter as a null halfway through a
 * representative's live call, where it surfaces as a wrong determination rather than an error. A
 * server that cannot support the feature should prevent the service from starting, not degrade it.
 *
 * <p>Requirements come from {@code contracts/fhir-requirements.md}. Only <em>read</em> interactions
 * are checked — write support is deliberately not required and deliberately not used (FR-018).
 *
 * <p>Absent under the {@code db} profile, where the source of record is SQL Server and no FHIR server is
 * contacted at all. Leaving it active there would produce a startup warning about an unreachable server
 * that is not being used, training whoever reads the log to ignore it.
 */
@Component
@org.springframework.context.annotation.Profile("!db")
public class CapabilityStatementVerifier {

  private static final Logger log = LoggerFactory.getLogger(CapabilityStatementVerifier.class);

  /** Resource type to the search parameters this feature depends on. */
  private static final Map<String, Set<String>> REQUIRED_SEARCH_PARAMS =
      Map.of(
          "Patient", Set.of("identifier", "family", "given", "birthdate"),
          "Coverage", Set.of("beneficiary", "status", "payor"),
          "CoverageEligibilityResponse", Set.of("patient"));

  private static final Set<String> REQUIRED_READ_ONLY = Set.of("Organization", "InsurancePlan");

  private final IGenericClient client;
  private final boolean failFast;

  public CapabilityStatementVerifier(
      IGenericClient client,
      @org.springframework.beans.factory.annotation.Value("${eligibility.fhir.verify-on-startup:true}")
          boolean failFast) {
    this.client = client;
    this.failFast = failFast;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void verify() {
    try {
      verifyOrThrow();
    } catch (RuntimeException e) {
      if (failFast) {
        throw e;
      }
      // Development only, and never the default. The service stays up so the HTTP surface can be
      // exercised, but nothing is silently faked: any eligibility request will still fail at the FHIR
      // call and surface as a 502 (FR-036). An unreachable source produces an error, never a
      // determination — that guarantee is unaffected by this flag.
      log.warn(
          "FHIR capability check failed and eligibility.fhir.verify-on-startup=false, so startup"
              + " continues. Eligibility requests WILL fail until the FHIR server is reachable: {}",
          e.getMessage());
    }
  }

  private void verifyOrThrow() {
    CapabilityStatement statement =
        client.capabilities().ofType(CapabilityStatement.class).execute();

    List<String> problems = new ArrayList<>();

    String version = statement.getFhirVersion() == null ? "unknown" : statement.getFhirVersion().toCode();
    if (!version.startsWith("4.0")) {
      // R4 is what the payer implementation guides target; a different version would silently change
      // element semantics the mappers depend on.
      problems.add("server reports FHIR version " + version + ", this feature requires R4 (4.0.x)");
    }

    Map<String, Set<String>> available = collectSearchParams(statement);

    REQUIRED_SEARCH_PARAMS.forEach(
        (resource, params) -> {
          Set<String> supported = available.get(resource);
          if (supported == null) {
            problems.add("resource " + resource + " is not supported");
            return;
          }
          params.stream()
              .filter(p -> !supported.contains(p))
              .forEach(p -> problems.add(resource + " does not support search parameter '" + p + "'"));
        });

    REQUIRED_READ_ONLY.stream()
        .filter(resource -> !available.containsKey(resource))
        .forEach(resource -> problems.add("resource " + resource + " is not supported"));

    if (!problems.isEmpty()) {
      throw new IllegalStateException(
          "FHIR server does not meet the requirements in contracts/fhir-requirements.md:\n  - "
              + String.join("\n  - ", problems));
    }

    log.info(
        "FHIR capability check passed: version {}, {} required resources available",
        version,
        REQUIRED_SEARCH_PARAMS.size() + REQUIRED_READ_ONLY.size());
  }

  private static Map<String, Set<String>> collectSearchParams(CapabilityStatement statement) {
    Map<String, Set<String>> byResource = new java.util.HashMap<>();
    statement.getRest().stream()
        .flatMap(rest -> rest.getResource().stream())
        .forEach(
            resource ->
                byResource
                    .computeIfAbsent(resource.getType(), k -> new java.util.HashSet<>())
                    .addAll(resource.getSearchParam().stream().map(sp -> sp.getName()).toList()));
    return byResource;
  }
}
