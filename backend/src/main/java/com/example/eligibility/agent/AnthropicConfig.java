package com.example.eligibility.agent;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The Anthropic client for Agent Mode (T074).
 *
 * <h2>Credentials never appear in configuration</h2>
 *
 * <p>{@code fromEnv()} reads {@code ANTHROPIC_API_KEY} from the environment. There is deliberately no
 * {@code eligibility.agent.api-key} property: a key in application.yml is a key in version control one
 * careless commit later, which the constitution's Operational Constraints forbid outright.
 *
 * <h2>Model parameters that do NOT belong here</h2>
 *
 * <p>Worth stating because they are the natural things to reach for, and on {@code claude-opus-5} each
 * one is an HTTP 400 rather than a warning:
 *
 * <ul>
 *   <li>{@code temperature}, {@code top_p}, {@code top_k} — removed. Behaviour is steered by prompt and
 *       by {@code effort}, nothing else.
 *   <li>{@code thinking.budget_tokens} — removed. Thinking is adaptive and <strong>on by default</strong>
 *       on this model, so there is nothing to enable and no budget to set.
 * </ul>
 *
 * <p>{@code max_tokens} caps thinking <em>and</em> visible response together. A value sized for the answer
 * alone truncates mid-sentence once the model thinks, which is why the configured default is generous
 * rather than tight. The real spend control is {@link com.example.eligibility.agent.budget.InquiryBudget},
 * checked between turns (FR-020).
 */
@Configuration
public class AnthropicConfig {

  private static final Logger log = LoggerFactory.getLogger(AnthropicConfig.class);

  /**
   * Fails fast when the key is absent rather than at the first inquiry.
   *
   * <p>A missing key discovered mid-call surfaces to a representative as a failed eligibility inquiry,
   * which looks like a data problem. At startup it is unmistakably a configuration problem.
   */
  @Bean
  public AnthropicClient anthropicClient(
      @Value("${eligibility.agent.request-timeout-ms:120000}") long requestTimeoutMs) {

    if (System.getenv("ANTHROPIC_API_KEY") == null || System.getenv("ANTHROPIC_API_KEY").isBlank()) {
      throw new IllegalStateException(
          "ANTHROPIC_API_KEY is not set. Agent Mode cannot start without it. Set it in the environment —"
              + " never in application.yml, and never in a committed file.");
    }

    log.info("Anthropic client configured, request timeout {}ms", requestTimeoutMs);

    return AnthropicOkHttpClient.builder()
        .fromEnv()
        // Longer than the HTTP request timeout the representative sees, on purpose: the inquiry-level
        // stop is InquiryBudget's wall-clock check, which produces an explicit BudgetExceededException
        // the representative can act on. A transport timeout here would surface as a generic I/O error
        // and lose that distinction (FR-020).
        .timeout(Duration.ofMillis(requestTimeoutMs))
        .build();
  }
}
