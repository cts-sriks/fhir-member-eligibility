package com.example.eligibility.security;

import com.example.eligibility.domain.model.ids.PayerId;
import com.example.eligibility.domain.model.ids.RepId;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Authentication and the payer-scope claim (FR-029).
 *
 * <p>Everything is denied by default and the actuator health endpoint is the only anonymous path. An
 * endpoint added later is therefore locked until someone opens it deliberately, rather than exposed
 * until someone notices.
 *
 * <p>The audit endpoints require a distinct {@code auditor} role: a representative can query members
 * but must not read inquiry traces, which contain other representatives' activity.
 *
 * <p>This chain is absent only under the development {@code noauth} profile, where
 * {@link NoAuthSecurityConfig} replaces it wholesale. Replacing rather than relaxing is deliberate:
 * there is no property on this class that opens it up, so no configuration mistake can turn a real
 * deployment into an open one.
 */
@Configuration
@EnableWebSecurity
@org.springframework.context.annotation.Profile("!noauth")
public class SecurityConfig {

  /** Claim carrying the payer identifiers a representative may serve. */
  static final String PAYER_SCOPE_CLAIM = "payer_scope";

  @Bean
  public SecurityFilterChain filterChain(HttpSecurity http) throws Exception {
    http.csrf(csrf -> csrf.disable()) // Stateless bearer-token API; no cookie to forge.
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .authorizeHttpRequests(
            auth ->
                auth.requestMatchers("/actuator/health")
                    .permitAll()
                    .requestMatchers("/api/v1/audit/**")
                    .hasAuthority("ROLE_auditor")
                    .anyRequest()
                    .authenticated())
        .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> {}));
    return http.build();
  }

  /**
   * Build the principal from token claims only.
   *
   * <p>Never from a request parameter, a header the client controls, or anything a model produced.
   * That is what makes FR-035 hold under prompt injection: the scope is not an input the agent can
   * reach, so no amount of persuasion widens it.
   *
   * <p>A missing claim yields an <em>empty</em> scope, not an unrestricted one. A token that forgot
   * to say what it is allowed to do is allowed to do nothing.
   */
  public static RepPrincipal principalFrom(Jwt jwt) {
    RepId repId = new RepId(jwt.getSubject());
    List<String> claim = jwt.getClaimAsStringList(PAYER_SCOPE_CLAIM);
    Set<PayerId> payers =
        claim == null
            ? Set.of()
            : claim.stream().filter(s -> !s.isBlank()).map(PayerId::new).collect(Collectors.toUnmodifiableSet());
    return new RepPrincipal(repId, payers);
  }
}
