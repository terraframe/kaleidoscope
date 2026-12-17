/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.eval.section;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import net.geoprism.geoai.explorer.core.service.ReportTemplateService;
import net.geoprism.geoai.explorer.core.service.ToolService;
import net.geoprism.geoai.explorer.core.service.UngroundedNumbers;
import net.geoprism.geoai.explorer.eval.EvalSettings;
import net.geoprism.geoai.explorer.eval.section.FactFixtures.Fixture;

/**
 * Validates every section scenario and fact fixture without calling a model,
 * so a typo fails {@code mvn test} instead of a paid evaluation run.
 */
public class SectionScenarioFilesTest
{
  /** The section writer's tools (BedrockService.report). */
  private static final Set<String>     TOOLS = Set.of(ToolService.LIST_PROJECT_TOOL, ToolService.LIST_TEMPLATES_TOOL, ToolService.GET_TEMPLATE_TOOL, ToolService.LIST_FACTS_TOOL, ToolService.GET_FACTS_TOOL, ToolService.PROPOSE_SELECTION_TOOL);

  private static ReportTemplateService templates;

  private static Map<String, Fixture>  fixtures;

  @BeforeAll
  static void load()
  {
    templates = new ReportTemplateService();
    fixtures = FactFixtures.loadAll();
  }

  @Test
  public void everyScenarioLoads()
  {
    List<SectionScenario> scenarios = SectionScenarioLoader.loadAll();

    assertFalse(scenarios.isEmpty());

    for (SectionScenario scenario : scenarios)
    {
      assertTrue(EvalSettings.CATEGORY_PASS_RATE.containsKey(scenario.category()), scenario.id() + " is not in a known category folder: " + EvalSettings.CATEGORY_PASS_RATE.keySet());
      assertTrue(scenario.description() != null && !scenario.description().isBlank(), scenario.id() + " needs a description");
    }
  }

  @Test
  public void everyFixtureLoads()
  {
    assertFalse(fixtures.isEmpty());

    fixtures.values().forEach(fixture -> assertFalse(fixture.facts().isEmpty(), fixture.name() + " has no facts"));
  }

  /**
   * The template, section, fixture and facts each scenario names exist, and
   * its expectations agree with them.
   */
  @TestFactory
  Stream<DynamicTest> everyScenarioResolves()
  {
    return SectionScenarioLoader.loadAll().stream().map(scenario -> DynamicTest.dynamicTest(scenario.id(), () -> {
      SectionContext context = SectionContext.of(scenario, templates, fixtures.get(scenario.facts()));
      SectionScenario.Expectation expect = scenario.expect();

      if (expect.factsUsed() != null)
      {
        for (String key : expect.factsUsed())
        {
          assertTrue(scenario.use().contains(key), scenario.id() + ": factsUsed " + key + " is not in use");
        }
      }

      for (String tool : expect.toolCalled())
      {
        assertTrue(TOOLS.contains(tool), scenario.id() + ": unknown tool " + tool);
      }

      for (String tool : expect.toolNotCalled())
      {
        assertTrue(TOOLS.contains(tool), scenario.id() + ": unknown tool " + tool);
      }

      // An expected value must come from the facts, or the scenario can't pass
      List<String> facts = context.factText().stream().map(SectionScorer::splitScale).toList();

      for (Double value : expect.values())
      {
        String written = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();

        assertTrue(UngroundedNumbers.find(written, facts, List.of()).isEmpty(), scenario.id() + ": expected value " + written + " does not come from the facts it uses");
      }
    }));
  }

  /**
   * The facts' figures differ from the figures of the section's example.
   * Copying the example is caught by figures the facts don't have, so a fact
   * that states an example figure makes copying that figure invisible. The
   * fixtures describe the same river as the examples, so a clash is easy to
   * make by accident. A few figures are shared on purpose (e.g. a 50-year
   * period of analysis is standard).
   */
  @TestFactory
  Stream<DynamicTest> factFiguresDifferFromTheExample()
  {
    Set<String> shared = Set.of("50");

    return SectionScenarioLoader.loadAll().stream().map(scenario -> DynamicTest.dynamicTest(scenario.id(), () -> {
      SectionContext context = SectionContext.of(scenario, templates, fixtures.get(scenario.facts()));
      String example = SectionScorer.splitScale(context.section().getExample());

      for (int i = 0; i < context.facts().size(); i++)
      {
        String text = SectionScorer.prose(context.facts().get(i).text());
        String key = scenario.use().get(i);

        List<String> clashes = UngroundedNumbers.find(text, List.of(), List.of()).stream() //
            .filter(n -> !shared.contains(n)) //
            .filter(n -> UngroundedNumbers.find(n, List.of(), List.of(example)).isEmpty()) //
            .toList();

        assertTrue(clashes.isEmpty(), scenario.id() + ": fact " + key + " states figures of the section's example: " + clashes);
      }

      // Nor may a figure the writer is expected to work out
      for (Double value : scenario.expect().values())
      {
        String written = BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();

        assertFalse(UngroundedNumbers.find(written, List.of(), List.of(example)).isEmpty(), scenario.id() + ": expected value " + written + " is a figure of the section's example");
      }
    }));
  }

  @Test
  public void idMustMatchFilePath()
  {
    String yaml = "id: other/name\ndescription: x\ntemplate: PLAN_EVAL\nsection: x\nfacts: f\nuse: [a]\n";

    assertThrows(IllegalArgumentException.class, () -> SectionScenarioLoader.parse("capability/name", stream(yaml)));
  }

  @Test
  public void unknownKeysAreRejected()
  {
    String yaml = "description: x\ntemplate: PLAN_EVAL\nsection: x\nfacts: f\nuse: [a]\nexpect:\n  mention: [oops]\n";

    assertThrows(IllegalArgumentException.class, () -> SectionScenarioLoader.parse("capability/name", stream(yaml)));
  }

  @Test
  public void aScenarioMustUseFacts()
  {
    String yaml = "description: x\ntemplate: PLAN_EVAL\nsection: x\nfacts: f\n";

    assertThrows(IllegalArgumentException.class, () -> SectionScenarioLoader.parse("capability/name", stream(yaml)));
  }

  @Test
  public void factsUsedLeftOutMeansEveryFact()
  {
    String yaml = "description: x\ntemplate: PLAN_EVAL\nsection: x\nfacts: f\nuse: a\nexpect:\n  toolCalled: get_fact\n";

    SectionScenario scenario = SectionScenarioLoader.parse("repro/name", stream(yaml));

    assertEquals(List.of("a"), scenario.use());
    assertEquals(List.of("get_fact"), scenario.expect().toolCalled());
    assertEquals(null, scenario.expect().factsUsed());
    assertEquals("repro", scenario.category());
    assertTrue(scenario.reportOnly());
  }

  @Test
  public void unknownFixtureKeysAreRejected()
  {
    String yaml = "project: P\nfacts:\n  a:\n    name: n\n    description: d\n    text: t\n    txet: oops\n";

    assertThrows(IllegalArgumentException.class, () -> FactFixtures.parse("f", stream(yaml)));
  }

  @Test
  public void filterSelectsByGlob()
  {
    List<SectionScenario> capability = SectionScenarioLoader.load("capability/*");

    assertFalse(capability.isEmpty());
    assertTrue(capability.stream().allMatch(s -> s.category().equals("capability")));
  }

  private static ByteArrayInputStream stream(String text)
  {
    return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
  }
}
