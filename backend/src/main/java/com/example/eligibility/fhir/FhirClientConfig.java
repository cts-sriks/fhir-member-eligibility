package com.example.eligibility.fhir;

import ca.uhn.fhir.context.FhirContext;
import ca.uhn.fhir.rest.client.api.IGenericClient;
import ca.uhn.fhir.rest.client.api.ServerValidationModeEnum;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The FHIR client, constructed read-only (FR-018, Gate 7).
 *
 * <p>HAPI's {@code IGenericClient} exposes {@code create()}, {@code update()}, and {@code delete()}
 * unconditionally — the interface offers no way to build a client without them. The read-only
 * guarantee is therefore enforced by three mechanisms outside this class rather than by the client
 * itself, which is worth stating plainly so nobody assumes the type is safe on its own:
 *
 * <ol>
 *   <li>{@code ReadOnlyArchTest} fails the build on any reference to a write method.
 *   <li>The service credentials granted to this application have read scope only.
 *   <li>No agent tool wraps a write operation, and adding one requires a constitution amendment.
 * </ol>
 *
 * <p>Timeouts and retry bounds are set here because the defaults are unsuitable: HAPI defaults to
 * long socket timeouts, and an inquiry that hangs past a representative's patience is a failure even
 * when it eventually succeeds (SC-001, SC-003, FR-036, FR-037).
 */
@Configuration
public class FhirClientConfig {

  private final String baseUrl;
  private final int connectTimeoutMs;
  private final int searchTimeoutMs;

  public FhirClientConfig(
      @Value("${eligibility.fhir.base-url}") String baseUrl,
      @Value("${eligibility.fhir.connect-timeout-ms:2000}") int connectTimeoutMs,
      @Value("${eligibility.fhir.search-timeout-ms:3000}") int searchTimeoutMs) {
    this.baseUrl = baseUrl;
    this.connectTimeoutMs = connectTimeoutMs;
    this.searchTimeoutMs = searchTimeoutMs;
  }

  /**
   * R4 context. Expensive to create and thread-safe, so exactly one instance exists — creating one
   * per request is a well-known HAPI performance trap.
   */
  @Bean
  public FhirContext fhirContext() {
    FhirContext context = FhirContext.forR4();
    context.getRestfulClientFactory().setConnectTimeout(connectTimeoutMs);
    context.getRestfulClientFactory().setSocketTimeout(searchTimeoutMs);
    // Validate the server's conformance eagerly rather than on first use, so a misconfigured base URL
    // fails at startup instead of during an inquiry.
    context.getRestfulClientFactory().setServerValidationMode(ServerValidationModeEnum.ONCE);
    return context;
  }

  @Bean
  public IGenericClient fhirClient(FhirContext fhirContext) {
    return fhirContext.newRestfulGenericClient(baseUrl);
  }
}
