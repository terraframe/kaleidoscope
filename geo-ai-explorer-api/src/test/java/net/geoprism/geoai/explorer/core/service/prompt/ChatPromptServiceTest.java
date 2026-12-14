package net.geoprism.geoai.explorer.core.service.prompt;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import net.geoprism.geoai.explorer.core.config.AppProperties;
import net.geoprism.geoai.explorer.core.service.format.ResponseFormatResolver;
import net.geoprism.geoai.explorer.core.service.format.SectionedResponseFormat;

/**
 * Fast, deterministic guards on the chat agent prompts (no LLM calls). These
 * protect the chat agent from regressions that are cheap to catch statically:
 * prompts that fail to format, prompts that silently grow too large, and the
 * geometry / map statement rules going missing.
 */
public class ChatPromptServiceTest
{
  /*
   * Size budgets, in characters, for the fully rendered chat prompts. They are
   * intentionally tight: the chat agent's reliability is paramount, and every
   * addition to its prompt competes for its attention. If you need to grow a
   * prompt past its budget, re-run the chat agent integration tests
   * (BedrockServiceIntegrationTest, ChatAgentReliabilityIntegrationTest)
   * before raising the number.
   */
  // Includes the NSI occupancy type taxonomy (SharedPrompt.spnOccupancyTypes),
  // about 4,500 chars of it.
  private static final int SPN_CHAT_PROMPT_BUDGET          = 32_000;

  private static final int KALEIDOSCOPE_CHAT_PROMPT_BUDGET = 28_500;

  private static AppProperties properties()
  {
    AppProperties properties = mock(AppProperties.class);
    when(properties.getLpgPrefix()).thenReturn("https://spn.geoprism.net#");
    when(properties.getSparqlGraph()).thenReturn("https://spn.geoprism.net/spn");
    return properties;
  }

  static String spnChatPrompt()
  {
    SpnChatPromptService service = new SpnChatPromptService();
    ReflectionTestUtils.setField(service, "properties", properties());
    ReflectionTestUtils.setField(service, "metadata", new SpnMetadataService());
    return service.getPrompt();
  }

  static String kaleidoscopeChatPrompt()
  {
    KaleidoscopeChatPromptService service = new KaleidoscopeChatPromptService();
    ReflectionTestUtils.setField(service, "properties", properties());
    return service.getPrompt();
  }

  private static ResponseFormatResolver sectioned()
  {
    ResponseFormatResolver resolver = mock(ResponseFormatResolver.class);
    when(resolver.get()).thenReturn(new SectionedResponseFormat());
    return resolver;
  }

  static String spnSectionedChatPrompt()
  {
    SpnChatPromptService service = new SpnChatPromptService();
    ReflectionTestUtils.setField(service, "properties", properties());
    ReflectionTestUtils.setField(service, "metadata", new SpnMetadataService());
    ReflectionTestUtils.setField(service, "responseFormats", sectioned());
    return service.getPrompt();
  }

  static String kaleidoscopeSectionedChatPrompt()
  {
    KaleidoscopeChatPromptService service = new KaleidoscopeChatPromptService();
    ReflectionTestUtils.setField(service, "properties", properties());
    ReflectionTestUtils.setField(service, "responseFormats", sectioned());
    return service.getPrompt();
  }

  @Test
  public void testPromptsFormat()
  {
    // A stray '%' in a prompt component throws at runtime from String.formatted
    assertDoesNotThrow(ChatPromptServiceTest::spnChatPrompt);
    assertDoesNotThrow(ChatPromptServiceTest::kaleidoscopeChatPrompt);
  }

  @Test
  public void testGeometryAndMapStatementRules()
  {
    for (String prompt : new String[] { spnChatPrompt(), kaleidoscopeChatPrompt() })
    {
      // The chat agent knows geometries exist and how they are stored
      assertTrue(prompt.contains("Geometries"));
      assertTrue(prompt.contains("geo:hasGeometry"));
      assertTrue(prompt.contains("geo:asWKT"));
      assertTrue(prompt.contains("potentially gigantic"));
      assertTrue(prompt.contains("Do NOT select ?wkt"));

      // And that geometries belong in the audit map statement
      assertTrue(prompt.contains("Map Statement (visual audit)"));
      assertTrue(prompt.contains("audit your results visually on a map"));
      assertTrue(prompt.contains("lowest-level objects"));
      assertTrue(prompt.contains("- mapStatement:"));
    }
  }

  @Test
  public void testKaleidoscopeExecutedAggregateExampleHasNoGeometry()
  {
    String section = kaleidoscopeChatPrompt().split("Aggregation functions", 2)[1].split("Usecase 1: 'budget line item'", 2)[0];

    assertTrue(section.contains("?totalPopulation"));
    assertTrue(!section.contains("geo:asWKT"), "The executed-query aggregate example must not fetch geometries");
  }

  /**
   * Every query example names the graph: the model copies examples, and an
   * example without FROM teaches it to query the default graph, which has no
   * data. A query example starts at its PREFIX lines; its first SELECT must
   * have a FROM or GRAPH clause before its WHERE.
   */
  @Test
  public void testEveryQueryExampleNamesTheGraph()
  {
    for (String prompt : new String[] { spnChatPrompt(), spnSectionedChatPrompt(), kaleidoscopeChatPrompt() })
    {
      String[] examples = prompt.split("PREFIX rdf:");

      for (int i = 1; i < examples.length; i++)
      {
        String example = examples[i];
        int select = example.indexOf("SELECT");
        int where = example.indexOf("WHERE", Math.max(select, 0));

        if (select == -1 || where == -1)
        {
          continue;
        }

        String head = example.substring(select, where);

        assertTrue(head.contains("FROM <") || head.contains("FROM NAMED") || example.substring(where, Math.min(example.length(), where + 200)).contains("GRAPH"), "A query example does not name the graph:\n" + example.substring(0, Math.min(example.length(), where + 200)));
      }
    }
  }

  @Test
  public void testPromptSizeBudget()
  {
    String spn = spnChatPrompt();
    String kaleidoscope = kaleidoscopeChatPrompt();

    System.out.println("Spn chat prompt: " + spn.length() + " chars");
    System.out.println("Kaleidoscope chat prompt: " + kaleidoscope.length() + " chars");

    assertTrue(spn.length() <= SPN_CHAT_PROMPT_BUDGET, "Spn chat prompt is " + spn.length() + " chars, budget is " + SPN_CHAT_PROMPT_BUDGET);
    assertTrue(kaleidoscope.length() <= KALEIDOSCOPE_CHAT_PROMPT_BUDGET, "Kaleidoscope chat prompt is " + kaleidoscope.length() + " chars, budget is " + KALEIDOSCOPE_CHAT_PROMPT_BUDGET);
  }

  @Test
  public void testSectionedPrompts()
  {
    for (String prompt : new String[] { spnSectionedChatPrompt(), kaleidoscopeSectionedChatPrompt() })
    {
      // The output contract is the sections, not JSON
      assertTrue(prompt.contains("5. Write the response in the sections described below."));
      assertTrue(prompt.contains("### ANSWER"));
      assertTrue(prompt.contains("### MAP_STATEMENT"));
      assertTrue(prompt.contains("### MAP_DESCRIPTION"));
      assertTrue(prompt.contains("You may format the ANSWER section with markdown."));
      assertTrue(!prompt.contains("JSON object"), "The sectioned prompt still describes a JSON response");
      assertTrue(!prompt.contains("the text field"), "The sectioned prompt still refers to the text field");

      // Locations are referenced by handle, and the graph by its placeholder
      assertTrue(prompt.contains("[Structure 2012X](loc:12)"));
      assertTrue(!prompt.contains("full URI of the location"));
      assertTrue(prompt.contains("<GRAPH>"));
      assertTrue(!prompt.contains("https://spn.geoprism.net/spn"), "The sectioned prompt contains the real graph IRI");

      // The rest of the prompt is unchanged
      assertTrue(prompt.contains("Map Statement (visual audit)"));
      assertTrue(prompt.contains("Do NOT select ?wkt"));
    }

    assertTrue(spnSectionedChatPrompt().length() <= SPN_CHAT_PROMPT_BUDGET);
    assertTrue(kaleidoscopeSectionedChatPrompt().length() <= KALEIDOSCOPE_CHAT_PROMPT_BUDGET);
  }
}
