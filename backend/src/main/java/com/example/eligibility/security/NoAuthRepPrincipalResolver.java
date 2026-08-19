package com.example.eligibility.security;

import com.example.eligibility.domain.model.ids.PayerId;
import com.example.eligibility.domain.model.ids.RepId;
import jakarta.annotation.PostConstruct;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * Local development without an identity provider: a fixed representative, no token required.
 *
 * <p>Exists so the feature can be demonstrated without standing up an OIDC provider or pasting a minted
 * JWT into a form field. Active only under the {@code noauth} profile, which {@link NoAuthSecurityConfig}
 * refuses to load unless {@code dev} is also active — so a production deployment cannot reach it even by
 * setting the profile.
 *
 * <h2>What is bypassed and what is not</h2>
 *
 * <p>Only <strong>authentication</strong> — the question of who is calling. <strong>Authorization</strong>
 * still runs in full: this resolver returns a principal with a real, finite payer scope, and
 * {@link PayerScopeAuthorizationService} filters coverages against it exactly as in production. That
 * distinction is deliberate. A bypass that granted every payer would silently disable FR-029 and FR-035,
 * and the demo would then be showing behaviour the product does not have.
 *
 * <p>To exercise the refusal path, narrow the scope:
 * {@code --eligibility.dev.no-auth-payer-scope=payer-other-health}.
 */
@Component
@Profile("noauth")
public class NoAuthRepPrincipalResolver implements RepPrincipalResolver {

  private static final Logger log = LoggerFactory.getLogger(NoAuthRepPrincipalResolver.class);

  private final RepPrincipal fixedPrincipal;

  public NoAuthRepPrincipalResolver(
      @Value("${eligibility.dev.no-auth-rep-id:dev-rep-001}") String repId,
      @Value("${eligibility.dev.no-auth-payer-scope:payer-example-health,payer-other-health}")
          List<String> payerScope) {

    Set<PayerId> payers =
        payerScope.stream()
            .map(String::trim)
            .filter(s -> !s.isBlank())
            .map(PayerId::new)
            .collect(Collectors.toUnmodifiableSet());

    if (payers.isEmpty()) {
      // An empty scope would make every inquiry return 403 and look like a bug in authorization rather
      // than an empty configuration value.
      throw new IllegalStateException(
          "eligibility.dev.no-auth-payer-scope is empty; the no-auth principal would be authorized for"
              + " nothing and every inquiry would be refused");
    }

    this.fixedPrincipal = new RepPrincipal(new RepId(repId), payers);
  }

  @PostConstruct
  void warn() {
    log.warn(
        "AUTHENTICATION IS DISABLED (profile 'noauth'). Every request is attributed to {} with payer"
            + " scope {}. Authorization still applies. Never enable this profile anywhere real.",
        fixedPrincipal.repId().value(),
        fixedPrincipal.authorizedPayers().stream().map(PayerId::value).sorted().toList());
  }

  /**
   * Ignores the token entirely.
   *
   * <p>Deliberately does not prefer a token when one happens to be present. Two possible identities on
   * one path is how a bypass survives past the moment it stops being wanted: with a fallback, requests
   * keep succeeding after the token stops being read, and nobody notices.
   */
  @Override
  public RepPrincipal resolve(Jwt jwt) {
    return fixedPrincipal;
  }
}
