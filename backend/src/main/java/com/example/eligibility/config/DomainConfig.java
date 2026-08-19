package com.example.eligibility.config;

import com.example.eligibility.domain.DeterminationEngine;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires domain services into the application context.
 *
 * <p>This class exists because {@link DeterminationEngine} carries no Spring annotations and must not:
 * {@code DomainPurityArchTest} forbids anything in {@code domain} from depending on Spring, so the
 * engine cannot annotate itself into existence. Component scanning therefore never finds it, and the
 * context fails at startup with an unsatisfied dependency — which is precisely how this gap was found.
 *
 * <p>Declaring the bean here rather than relaxing the ArchUnit rule keeps the trade the right way
 * round. The rule is what lets the whole FR-004 truth table be exercised with plain objects and no
 * container; one line of explicit wiring is a small price for that, and the alternative would put a
 * framework dependency on the most consequential logic in the feature.
 */
@Configuration
public class DomainConfig {

  /**
   * Stateless and thread-safe — it holds no fields — so a single shared instance is correct.
   *
   * <p>Both the Query Mode service and the Agent Mode loop receive this same bean, which is the
   * concrete form of FR-003: there is one determination path because there is literally one object.
   */
  @Bean
  public DeterminationEngine determinationEngine() {
    return new DeterminationEngine();
  }
}
