package com.example.eligibility.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * An open filter chain for local development (profile {@code noauth}).
 *
 * <p>Replaces {@link SecurityConfig}'s chain rather than relaxing it. That is the point: the production
 * chain has no "allow anonymous" switch to leave flipped, so there is no configuration value that turns
 * the real deployment into this one. Getting here requires naming the profile.
 *
 * <h2>The guard below is the important part of this class</h2>
 *
 * <p>Startup fails unless {@code dev} is also active. A profile named on a command line propagates
 * further than anyone expects — into a container image, a Helm values file, a CI job someone copied — and
 * an authentication bypass that fails closed on the way to production is worth more than one that merely
 * logs a warning nobody reads.
 */
@Configuration
@EnableWebSecurity
@Profile("noauth")
public class NoAuthSecurityConfig {

  private static final Logger log = LoggerFactory.getLogger(NoAuthSecurityConfig.class);

  public NoAuthSecurityConfig(Environment environment) {
    if (!environment.acceptsProfiles(org.springframework.core.env.Profiles.of("dev"))) {
      throw new IllegalStateException(
          "profile 'noauth' disables authentication and is permitted only alongside 'dev'. Active"
              + " profiles: "
              + String.join(",", environment.getActiveProfiles()));
    }
    log.warn(
        "SECURITY: all endpoints are open — no token is required and the audit endpoints are not"
            + " restricted to auditors. Local development only.");
  }

  @Bean
  public SecurityFilterChain noAuthFilterChain(HttpSecurity http) throws Exception {
    http.csrf(csrf -> csrf.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        // No oauth2ResourceServer at all. Leaving it configured but permissive would keep a JwtDecoder
        // in play and make an invalid token a 401 while an absent one succeeded — confusing in exactly
        // the situation this profile exists to simplify.
        .authorizeHttpRequests(auth -> auth.anyRequest().permitAll());
    return http.build();
  }
}
