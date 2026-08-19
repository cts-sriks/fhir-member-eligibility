package com.example.eligibility.security;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Resolves the representative behind a request.
 *
 * <p>Extracted into a port for one reason: local development needs a way to run without an identity
 * provider, and the alternative — a null check in the controller — would put the "no authentication"
 * case on the <em>same</em> code path as the authenticated one. A single implementation that tolerates a
 * missing token is a production hazard, because the tolerance stays in the binary after the reason for
 * it is gone.
 *
 * <p>Two implementations, selected by profile and mutually exclusive:
 *
 * <ul>
 *   <li>{@link JwtRepPrincipalResolver} — the real one. Reads token claims and nothing else.
 *   <li>{@link NoAuthRepPrincipalResolver} — {@code noauth} profile only. Returns a fixed principal and
 *       logs a warning on every request.
 * </ul>
 */
public interface RepPrincipalResolver {

  /**
   * The representative for this request.
   *
   * @param jwt the validated token, or {@code null} when no authentication ran
   * @throws IllegalStateException when a principal cannot be established, so an unattributable inquiry
   *     fails rather than proceeding anonymously — an inquiry with no representative cannot be audited
   *     against anyone (FR-030)
   */
  RepPrincipal resolve(Jwt jwt);
}
