package com.example.eligibility.agent;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;

/**
 * Loads versioned prompts from the classpath (Principle V).
 *
 * <p>Prompts are reviewable artefacts under version control, never strings concatenated at a call
 * site. A prompt edit changes model behaviour as surely as a code change and must go through the same
 * review and the same eval gate (Principle IV).
 *
 * <p><strong>Nothing dynamic is ever interpolated here, and that is enforced rather than intended.</strong>
 * {@code AgentBoundaryArchTest} forbids this class from depending on {@code domain.model} or
 * {@code java.time}, because interpolating a timestamp or a member detail into the system prompt would:
 *
 * <ul>
 *   <li>invalidate the prompt cache on <em>every</em> request — the cached prefix is a byte-for-byte
 *       match, so one varying character costs the entire cache (risk R-6); and
 *   <li>place PHI in the longest-lived, most-cached part of the request.
 * </ul>
 *
 * <p>Neither failure raises an error. The first shows up only as a cost line nobody attributes to the
 * change that caused it. Per-inquiry content belongs in the user turn, below the cache breakpoint.
 *
 * <p>Contents are cached in memory after first read — not for speed, but so the bytes sent to the API
 * are identical across requests for the lifetime of the process.
 */
@Component
public class PromptLibrary {

  private static final String PROMPT_PATH = "prompts/";

  private final Map<String, String> cache = new ConcurrentHashMap<>();

  /**
   * Load a prompt by versioned name, e.g. {@code "agent-system-v1"}.
   *
   * @throws IllegalStateException if the prompt is missing — a missing prompt is a deployment fault,
   *     not something to degrade around. Continuing with an empty system prompt would silently change
   *     every determination the agent makes.
   */
  public String load(String versionedName) {
    return cache.computeIfAbsent(versionedName, PromptLibrary::read);
  }

  private static String read(String versionedName) {
    ClassPathResource resource = new ClassPathResource(PROMPT_PATH + versionedName + ".md");
    if (!resource.exists()) {
      throw new IllegalStateException("prompt not found on the classpath: " + PROMPT_PATH + versionedName + ".md");
    }
    try (InputStream in = resource.getInputStream()) {
      return StreamUtils.copyToString(in, StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new IllegalStateException("could not read prompt " + versionedName, e);
    }
  }
}
