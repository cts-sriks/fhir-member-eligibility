package com.example.eligibility.security;

import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

/**
 * The real resolver: the representative comes from validated token claims and nowhere else.
 *
 * <p>Active in every profile except {@code noauth}, which means production and CI always use it.
 */
@Component
@Profile("!noauth")
public class JwtRepPrincipalResolver implements RepPrincipalResolver {

  @Override
  public RepPrincipal resolve(Jwt jwt) {
    if (jwt == null) {
      // The filter chain requires authentication, so a null token here means a misconfiguration rather
      // than an anonymous caller. Failing loudly beats inventing a principal to attribute the inquiry to.
      throw new IllegalStateException(
          "no authenticated token on a request that requires one — refusing to attribute this inquiry");
    }
    return SecurityConfig.principalFrom(jwt);
  }
}
