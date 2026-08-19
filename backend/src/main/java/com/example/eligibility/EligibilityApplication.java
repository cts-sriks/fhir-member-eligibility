package com.example.eligibility;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Service entry point.
 *
 * <p>Startup deliberately fails fast on two things rather than degrading: the audit datasource must be
 * reachable (an inquiry with no audit record violates FR-030), and the FHIR server must advertise the
 * capabilities this feature depends on ({@code CapabilityStatementVerifier}). Discovering either
 * halfway through a representative's live call is strictly worse than not starting.
 */
@SpringBootApplication
public class EligibilityApplication {

  public static void main(String[] args) {
    SpringApplication.run(EligibilityApplication.class, args);
  }
}
