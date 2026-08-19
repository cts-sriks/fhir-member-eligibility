package com.example.eligibility.security;

import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * A local JWT decoder for development only.
 *
 * <p>Exists because {@code SecurityConfig} enables an OAuth2 resource server, and Spring needs a
 * {@link JwtDecoder} to validate tokens. Without an identity provider configured the context fails at
 * startup with "a bean of type JwtDecoder could not be found" — which is exactly how this gap was
 * found, and is the correct failure: a service that cannot verify who is asking must not serve member
 * data.
 *
 * <p><strong>Guarded by {@code @Profile("dev")} deliberately.</strong> This accepts any token signed
 * with a shared secret, which is adequate for a laptop and unacceptable anywhere else. Production
 * supplies {@code spring.security.oauth2.resourceserver.jwt.issuer-uri} and Spring Boot autoconfigures
 * a decoder that validates real signatures, issuer, and expiry — this class is then never loaded.
 *
 * <p>The secret comes from the environment. Defaulting it in code would put a signing key in version
 * control, and a dev key that leaks into a non-dev deployment is a full authentication bypass.
 */
@Configuration
@Profile("dev")
public class DevJwtConfig {

  private final String secret;

  public DevJwtConfig(@Value("${eligibility.dev.jwt-secret}") String secret) {
    if (secret == null || secret.length() < 32) {
      // HS256 requires at least 256 bits. Failing loudly beats a weak key that silently works.
      throw new IllegalStateException(
          "eligibility.dev.jwt-secret must be at least 32 characters; set DEV_JWT_SECRET in the environment");
    }
    this.secret = secret;
  }

  @Bean
  public JwtDecoder devJwtDecoder() {
    return NimbusJwtDecoder.withSecretKey(new SecretKeySpec(secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256"))
        .macAlgorithm(MacAlgorithm.HS256)
        .build();
  }
}
