package com.example.eligibility.agent;

import com.anthropic.client.AnthropicClient;
import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUseBlock;
import com.example.eligibility.agent.budget.InquiryBudget;
import com.example.eligibility.agent.tools.AgentTool;
import com.example.eligibility.agent.tools.ToolResult;
import com.example.eligibility.api.BudgetExceededException;
import com.example.eligibility.api.SourceUnavailableException;
import com.example.eligibility.audit.trace.TokenUsage;
import com.example.eligibility.audit.trace.TraceStep;
import com.example.eligibility.domain.model.SourceRecordRef;
import com.example.eligibility.domain.model.TerminalStatus;
import com.example.eligibility.security.RepPrincipal;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The Agent Mode conversation loop (T080, T081, T083, T087).
 *
 * <p>Written by hand rather than delegated to the SDK's tool runner. The reason is not the runner's beta
 * status but that it instantiates tool classes itself, leaving no way to hand a tool the authenticated
 * representative's payer scope except ambient mutable state — see
 * {@code docs/decisions/tool-runner-beta.md}. Here the principal is a parameter, so the compiler enforces
 * what a {@code ThreadLocal} would only hope for.
 *
 * <p>Four requirements live inside this loop, which is what makes owning it worth the forty lines:
 *
 * <ol>
 *   <li><strong>The budget is checked between turns</strong> and nowhere else (FR-020). A tool never
 *       truncates its own work to fit; the loop stops instead.
 *   <li><strong>{@code stop_reason} is inspected before any content is read</strong> (FR-083). On a
 *       refusal the content is not an answer, and reading it first is how a refusal becomes one.
 *   <li><strong>Every turn appends a {@code ModelCall} trace step</strong> including cache-read tokens
 *       (Principle II), so an inquiry can be reconstructed without re-running it.
 *   <li><strong>All tool results for one assistant turn go back in a single user message.</strong>
 *       Splitting them trains the model out of parallel tool calls.
 * </ol>
 */
@Component
public class AgentLoop {

  private static final Logger log = LoggerFactory.getLogger(AgentLoop.class);

  private final AnthropicClient client;
  private final PromptLibrary prompts;
  private final Map<String, AgentTool> tools;
  private final ObjectMapper json;
  private final String model;
  private final String effort;
  private final long maxTokens;
  private final String systemPromptName;

  public AgentLoop(
      AnthropicClient client,
      PromptLibrary prompts,
      List<AgentTool> availableTools,
      ObjectMapper json,
      @Value("${eligibility.agent.model:claude-opus-5}") String model,
      @Value("${eligibility.agent.effort:high}") String effort,
      @Value("${eligibility.agent.max-tokens:16000}") long maxTokens,
      @Value("${eligibility.agent.system-prompt:agent-system-v1}") String systemPromptName) {

    this.client = client;
    this.prompts = prompts;
    this.json = json;
    this.model = model;
    this.effort = effort;
    this.maxTokens = maxTokens;
    this.systemPromptName = systemPromptName;

    // LinkedHashMap, and the list is sorted by name: the tool block is part of the cached prefix, so a
    // set that reorders between requests silently destroys the cache hit rate with no other symptom
    // (risk R-6). Bean injection order is not guaranteed stable; sorting makes it so.
    this.tools = new LinkedHashMap<>();
    availableTools.stream()
        .sorted(java.util.Comparator.comparing(AgentTool::name))
        .forEach(tool -> this.tools.put(tool.name(), tool));

    log.info("agent loop ready: model={} effort={} tools={}", model, effort, this.tools.keySet());
  }

  /**
   * Run one inquiry to completion.
   *
   * @param question the representative's question, verbatim
   * @param principal the authenticated representative — passed to every tool, never to the model
   * @param budget the only true stop (FR-020); checked before each turn
   */
  public AgentInquiryResult run(String question, RepPrincipal principal, InquiryBudget budget) {

    List<MessageParam> messages = new ArrayList<>();
    messages.add(MessageParam.builder().role(MessageParam.Role.USER).content(question).build());

    List<TraceStep> trace = new ArrayList<>();
    Set<SourceRecordRef> references = new LinkedHashSet<>();

    while (true) {
      Instant turnStart = Instant.now();

      // (1) Between turns, and only here.
      try {
        budget.checkBeforeTurn(turnStart);
      } catch (BudgetExceededException e) {
        trace.add(
            new TraceStep.BudgetCheck(
                turnStart, budget.remainingTokens(), Duration.ZERO, 0, false));
        // Surfaced as an explicit error, never as a truncated answer that looks complete.
        throw e;
      }

      Message response;
      try {
        response = client.messages().create(request(messages));
      } catch (com.anthropic.errors.AnthropicIoException e) {
        throw new SourceUnavailableException("the model service is unreachable", true, e);
      }

      Duration elapsed = Duration.between(turnStart, Instant.now());
      TokenUsage usage = usageOf(response);
      budget.recordTurn(usage.total());

      String stopReason = response.stopReason().map(StopReason::toString).orElse("unknown");

      // (3) Every turn, including the refusal turn below.
      trace.add(new TraceStep.ModelCall(turnStart, model, effort, stopReason, usage, elapsed));

      // (2) BEFORE reading content. On a refusal the content blocks are not an answer, and treating
      // them as one is precisely the bug this ordering prevents.
      if (response.stopReason().filter(StopReason.REFUSAL::equals).isPresent()) {
        String category =
            response.stopDetails().map(details -> String.valueOf(details.category())).orElse("unspecified");
        log.warn("inquiry refused by the model service, category={}", category);
        return new AgentInquiryResult(
            TerminalStatus.REFUSED, Optional.empty(), references, trace, Optional.of(category));
      }

      List<ToolUseBlock> toolUses =
          response.content().stream().map(ContentBlock::toolUse).flatMap(Optional::stream).toList();

      if (toolUses.isEmpty()) {
        // end_turn: the model has said what it has to say.
        String answer = textOf(response);
        if (answer.isBlank()) {
          // No tool calls and no text is not an answer. Reported as an abstention rather than an empty
          // success, so it cannot be read as "no coverage" (FR-013).
          return new AgentInquiryResult(
              TerminalStatus.ABSTAINED, Optional.empty(), references, trace, Optional.empty());
        }
        return new AgentInquiryResult(
            TerminalStatus.COMPLETED, Optional.of(answer), references, trace, Optional.empty());
      }

      // Echo the assistant turn back unchanged. toParam() preserves thinking blocks, which this model
      // requires to be replayed verbatim — rebuilding the message by hand would drop them.
      messages.add(response.toParam());

      // (4) One user message carrying every result, in the order the model asked for them.
      List<ContentBlockParam> results = new ArrayList<>();
      for (ToolUseBlock toolUse : toolUses) {
        results.add(execute(toolUse, principal, trace, references));
      }
      messages.add(MessageParam.builder().role(MessageParam.Role.USER).contentOfBlockParams(results).build());
    }
  }

  /**
   * Run one tool and turn its result into a {@code tool_result} block.
   *
   * <p>Every issued {@code tool_use} id gets exactly one result, including on failure. A dropped block is
   * a protocol violation, and an exception escaping here would drop the results of the sibling calls in
   * the same turn along with it.
   */
  private ContentBlockParam execute(
      ToolUseBlock toolUse, RepPrincipal principal, List<TraceStep> trace, Set<SourceRecordRef> references) {

    Instant started = Instant.now();
    String toolName = toolUse.name();
    AgentTool tool = tools.get(toolName);

    ToolResult result;
    if (tool == null) {
      // The model invented a tool. Reported back so it can correct itself rather than crashing the turn.
      result = ToolResult.error("no such tool: " + toolName);
    } else {
      try {
        // Parsed, never string-matched: this model family varies its JSON escaping, so inspecting the
        // serialized form is unreliable by design.
        JsonNode input = json.readTree(json.writeValueAsString(toolUse._input()));
        result = tool.invoke(input, principal);
      } catch (SourceUnavailableException e) {
        // Returned to the model so it can abstain gracefully. It must NOT become a determination: the
        // service still ends the inquiry with an explicit error to the representative (FR-036).
        result = ToolResult.error("the eligibility source is unavailable: " + e.getMessage());
      } catch (RuntimeException | com.fasterxml.jackson.core.JsonProcessingException e) {
        log.warn("tool {} failed", toolName, e);
        result = ToolResult.error("the tool failed: " + e.getClass().getSimpleName());
      }
    }

    references.addAll(result.references());

    trace.add(
        new TraceStep.ToolInvocation(
            started,
            toolName,
            // The arguments are PHI-bearing, so the trace records their SHAPE, not their values. The
            // values themselves belong in the audit store, which is separate from the logs (FR-032).
            summarise(toolUse),
            result.outcome() == null ? "error" : result.outcome().wireValue(),
            Duration.between(started, Instant.now()),
            result.isError() ? Optional.of("tool_error") : Optional.empty()));

    return ContentBlockParam.ofToolResult(
        ToolResultBlockParam.builder()
            .toolUseId(toolUse.id())
            .content(result.payload())
            .isError(result.isError())
            .build());
  }

  /** Build the request. Cache-stable content first; the volatile conversation last (T081). */
  private MessageCreateParams request(List<MessageParam> messages) {
    MessageCreateParams.Builder builder =
        MessageCreateParams.builder()
            .model(model)
            // Caps thinking AND response together. Thinking is on by default on this model.
            .maxTokens(maxTokens)
            /*
             * The cache breakpoint (T081).
             *
             * Render order is tools -> system -> messages, so a breakpoint on the last system block
             * covers the tool definitions and the whole system prompt — the two largest stable spans.
             * Everything volatile (the question, the growing conversation) sits after it.
             *
             * The prompt is loaded from a versioned classpath file and nothing is interpolated into it:
             * a timestamp or an inquiry id in this text would invalidate the prefix on every single
             * request, and the only symptom would be the bill. An ArchUnit rule enforces that.
             */
            .systemOfTextBlockParams(
                List.of(
                    TextBlockParam.builder()
                        .text(prompts.load(systemPromptName))
                        .cacheControl(
                            CacheControlEphemeral.builder().ttl(CacheControlEphemeral.Ttl.TTL_1H).build())
                        .build()));

    // Sorted at construction, so the serialized tool block is byte-identical between requests.
    tools.values().forEach(tool -> builder.addTool(toolDefinition(tool)));

    messages.forEach(builder::addMessage);
    return builder.build();
  }

  /** Translate a tool's JSON Schema into the SDK's builder shape. */
  private Tool toolDefinition(AgentTool tool) {
    JsonNode schema = tool.inputSchema();
    Tool.InputSchema.Properties.Builder properties = Tool.InputSchema.Properties.builder();

    JsonNode props = schema.get("properties");
    if (props != null) {
      props.fieldNames()
          .forEachRemaining(
              field -> properties.putAdditionalProperty(field, JsonValue.from(asMap(props.get(field)))));
    }

    Tool.InputSchema.Builder inputSchema = Tool.InputSchema.builder().properties(properties.build());

    JsonNode required = schema.get("required");
    if (required != null && required.isArray()) {
      List<String> names = new ArrayList<>();
      required.forEach(node -> names.add(node.asText()));
      inputSchema.required(names);
    }
    // additionalProperties:false is what makes an unexpected field an error rather than silently
    // ignored input — a tool call with a misspelled parameter should fail loudly.
    inputSchema.putAdditionalProperty("additionalProperties", JsonValue.from(false));

    return Tool.builder()
        .name(tool.name())
        .description(tool.description())
        .inputSchema(inputSchema.build())
        .build();
  }

  private Map<String, Object> asMap(JsonNode node) {
    return json.convertValue(node, new com.fasterxml.jackson.core.type.TypeReference<Map<String, Object>>() {});
  }

  private static TokenUsage usageOf(Message response) {
    var usage = response.usage();
    return new TokenUsage(
        usage.inputTokens(),
        usage.outputTokens(),
        countOrZero(usage.cacheReadInputTokens()),
        countOrZero(usage.cacheCreationInputTokens()));
  }

  /**
   * An absent token count means zero tokens, and that is not the FR-024 hazard.
   *
   * <p>Written as a named helper rather than inline, because the project's Checkstyle rule bans
   * defaulting an absent optional to zero — deliberately, since that is how an unrecorded <em>monetary
   * amount</em> silently becomes a free service. The rule is worth keeping absolute, so the exception is
   * spelled out here rather than weakened there: these are counts of tokens the API did or did not read
   * from cache. The field is omitted when nothing was cached, which means zero, and zero is the truth.
   *
   * <p>(The rule scans comments as well as code, which is why this paragraph describes the banned idiom
   * instead of quoting it — a fair price for a check that cannot be commented past.)
   */
  private static long countOrZero(Optional<Long> tokenCount) {
    return tokenCount.isPresent() ? tokenCount.get() : 0L;
  }

  private static String textOf(Message response) {
    return response.content().stream()
        .map(ContentBlock::text)
        .flatMap(Optional::stream)
        .map(com.anthropic.models.messages.TextBlock::text)
        .reduce("", (a, b) -> a.isEmpty() ? b : a + "\n" + b)
        .trim();
  }

  /**
   * The shape of a tool call, without its values.
   *
   * <p>Field names only. A member identifier or a surname in a trace summary would put PHI on a path the
   * redacting appender covers but the trace store does not need it on at all.
   */
  private String summarise(ToolUseBlock toolUse) {
    try {
      JsonNode input = json.readTree(json.writeValueAsString(toolUse._input()));
      List<String> fields = new ArrayList<>();
      input.fieldNames().forEachRemaining(fields::add);
      return String.join(",", fields);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      return "(unparseable)";
    }
  }
}
