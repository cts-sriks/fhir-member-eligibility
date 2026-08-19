package com.example.eligibility.agent;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.eligibility.agent.tools.AgentTool;
import com.example.eligibility.agent.tools.FindMemberV1;
import com.example.eligibility.agent.tools.GetBenefitDetailV1;
import com.example.eligibility.agent.tools.GetCoverageV1;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The tool contract cannot drift from contracts/agent-tools.md (T062).
 *
 * <p>A tool's {@code description} is what the model reads to decide when and how to call it, so editing
 * one is a behavioural change, not documentation maintenance. The contract document says as much and
 * requires the same eval gate for a description edit as for a schema change (Principle IV).
 *
 * <p>This test is what makes that enforceable. Without it the document and the annotations drift apart
 * silently — and the failure mode is not a crash but a model that stops distinguishing "no such member"
 * from "no coverage", with nothing to catch it but an eval run nobody triggered.
 *
 * <p>The comparison is whitespace-normalised on both sides. The document wraps its prose to fit a column
 * and the Java string concatenates across source lines; neither difference is meaningful to the model,
 * and asserting on them would make the test fail on reflow rather than on meaning.
 */
class ToolSchemaContractTest {

  private static final Path CONTRACT =
      Path.of("..", "specs", "001-fhir-eligibility-search", "contracts", "agent-tools.md");

  private static String contractText;
  private static ObjectMapper json;
  private static List<AgentTool> tools;

  @BeforeAll
  static void loadContract() throws IOException {
    assertThat(CONTRACT)
        .as("the contract document must be readable from the backend module directory")
        .exists();
    contractText = Files.readString(CONTRACT);
    json = new ObjectMapper();
    // Constructed directly rather than through Spring: this test is about the contract, and a context
    // that failed to start for an unrelated reason would report as a contract violation.
    tools =
        List.of(
            new FindMemberV1(null, json),
            new GetCoverageV1(null, null, null, json),
            new GetBenefitDetailV1(null, null, json));
  }

  @Nested
  @DisplayName("descriptions")
  class Descriptions {

    @Test
    @DisplayName("every tool's description appears verbatim in the contract document")
    void descriptionsMatch() {
      for (AgentTool tool : tools) {
        String documented = documentedDescription(tool.name());
        assertThat(normalise(tool.description()))
            .as(
                "%s: the Java description must match contracts/agent-tools.md verbatim. Editing a"
                    + " description is a behavioural change and needs an eval gate (Principle IV).",
                tool.name())
            .isEqualTo(normalise(documented));
      }
    }

    @Test
    @DisplayName("the contract documents exactly the tools that are implemented, and no others")
    void noUndocumentedOrMissingTools() {
      List<String> documented = documentedToolNames();
      List<String> implemented = tools.stream().map(AgentTool::name).sorted().toList();

      // Set equality in both directions. A documented-but-missing tool is a promise the model was never
      // given; an implemented-but-undocumented one is a capability that skipped the eval gate the
      // contract requires for any change to the tool surface (Principle IV).
      assertThat(implemented)
          .as("every documented tool is implemented, and no tool exists that the contract does not document")
          .containsExactlyInAnyOrderElementsOf(documented);
    }

    @Test
    @DisplayName("no description is empty or a placeholder")
    void descriptionsAreReal() {
      for (AgentTool tool : tools) {
        assertThat(tool.description())
            .as("%s description", tool.name())
            .isNotBlank()
            .doesNotContain("TODO")
            .hasSizeGreaterThan(200);
      }
    }
  }

  @Nested
  @DisplayName("input schemas")
  class Schemas {

    @Test
    @DisplayName("every documented property exists in the generated schema, with its description")
    void propertiesMatch() {
      for (AgentTool tool : tools) {
        JsonNode generated = tool.inputSchema();
        JsonNode documented = documentedSchema(tool.name());

        JsonNode documentedProps = documented.get("properties");
        JsonNode generatedProps = generated.get("properties");
        assertThat(generatedProps).as("%s has properties", tool.name()).isNotNull();

        documentedProps
            .fieldNames()
            .forEachRemaining(
                field -> {
                  JsonNode expected = documentedProps.get(field);
                  JsonNode actual = generatedProps.get(field);
                  assertThat(actual).as("%s.%s is present in the generated schema", tool.name(), field).isNotNull();
                  assertThat(actual.get("type").asText()).as("%s.%s type", tool.name(), field)
                      .isEqualTo(expected.get("type").asText());
                  // The parameter description steers the model as much as the tool description does.
                  assertThat(normalise(actual.get("description").asText()))
                      .as("%s.%s description", tool.name(), field)
                      .isEqualTo(normalise(expected.get("description").asText()));
                });

        // No extra properties: a field the model can send that the contract does not document is an
        // undocumented input, and additionalProperties:false makes it an error rather than ignored.
        assertThat(fieldNames(generatedProps))
            .as("%s exposes exactly the documented properties", tool.name())
            .containsExactlyInAnyOrderElementsOf(fieldNames(documentedProps));
      }
    }

    @Test
    @DisplayName("required fields match the contract")
    void requiredMatches() {
      for (AgentTool tool : tools) {
        JsonNode generated = tool.inputSchema().get("required");
        JsonNode documented = documentedSchema(tool.name()).get("required");

        List<String> generatedRequired = new ArrayList<>();
        if (generated != null) {
          generated.forEach(node -> generatedRequired.add(node.asText()));
        }
        List<String> documentedRequired = new ArrayList<>();
        if (documented != null) {
          documented.forEach(node -> documentedRequired.add(node.asText()));
        }

        assertThat(generatedRequired)
            .as("%s required fields", tool.name())
            .containsExactlyInAnyOrderElementsOf(documentedRequired);
      }
    }

    @Test
    @DisplayName("additionalProperties is false, so a misspelled parameter fails loudly")
    void additionalPropertiesForbidden() {
      for (AgentTool tool : tools) {
        assertThat(tool.inputSchema().get("additionalProperties").asBoolean())
            .as("%s additionalProperties", tool.name())
            .isFalse();
      }
    }
  }

  // ------------------------------------------------------------------ parsing

  /** The blockquote under a tool's "**Description** (verbatim in {@code @JsonClassDescription})" line. */
  private static String documentedDescription(String toolName) {
    String section = sectionFor(toolName);
    List<String> quoted = new ArrayList<>();
    boolean inQuote = false;
    for (String line : section.split("\r?\n")) {
      if (line.startsWith("> ")) {
        inQuote = true;
        quoted.add(line.substring(2).trim());
      } else if (inQuote && line.isBlank()) {
        break;
      }
    }
    assertThat(quoted).as("a blockquote description for %s", toolName).isNotEmpty();
    return String.join(" ", quoted);
  }

  /** The first fenced JSON block under "### Input schema" within a tool's section. */
  private static JsonNode documentedSchema(String toolName) {
    String section = sectionFor(toolName);
    int schemaHeading = section.indexOf("### Input schema");
    assertThat(schemaHeading).as("an Input schema heading for %s", toolName).isNotNegative();

    Matcher fence = Pattern.compile("```json\\s*(.*?)```", Pattern.DOTALL).matcher(section.substring(schemaHeading));
    assertThat(fence.find()).as("a fenced JSON schema for %s", toolName).isTrue();
    try {
      return json.readTree(fence.group(1));
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new AssertionError("the documented schema for " + toolName + " is not valid JSON", e);
    }
  }

  /** Everything from a tool's "## `name`" heading to the next "## " heading. */
  private static String sectionFor(String toolName) {
    String heading = "## `" + toolName + "`";
    int start = contractText.indexOf(heading);
    assertThat(start).as("a section for %s in the contract", toolName).isNotNegative();
    int next = contractText.indexOf("\n## ", start + heading.length());
    return next < 0 ? contractText.substring(start) : contractText.substring(start, next);
  }

  private static List<String> documentedToolNames() {
    List<String> names = new ArrayList<>();
    Matcher m = Pattern.compile("(?m)^## `([a-z_0-9]+)`\\s*$").matcher(contractText);
    while (m.find()) {
      names.add(m.group(1));
    }
    return names;
  }

  private static List<String> fieldNames(JsonNode node) {
    List<String> names = new ArrayList<>();
    node.fieldNames().forEachRemaining(names::add);
    return names;
  }

  /** Collapse all whitespace runs. Reflowing prose is not a contract change; wording is. */
  private static String normalise(String text) {
    return text.replaceAll("\\s+", " ").trim();
  }
}
