package net.geoprism.geoai.explorer.eval.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import org.apache.jena.query.QueryFactory;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import net.geoprism.geoai.explorer.core.service.ToolService;
import net.geoprism.geoai.explorer.eval.EvalSettings;
import net.geoprism.geoai.explorer.eval.check.ReferenceQueries;
import net.geoprism.geoai.explorer.eval.data.FixtureDataset;
import net.geoprism.geoai.explorer.eval.data.FixtureGraphQueryServiceTest;

/**
 * Validates every scenario and reference query without calling a model, so a
 * typo in a scenario fails {@code mvn test} instead of a paid evaluation run.
 */
public class ScenarioFilesTest
{
  private static final Set<String> TOOLS = Set.of(ToolService.QUERY_TOOL, ToolService.RESOLUTION_TOOL);

  @Test
  public void everyScenarioLoads()
  {
    List<Scenario> scenarios = ScenarioLoader.loadAll();

    assertFalse(scenarios.isEmpty());

    for (Scenario scenario : scenarios)
    {
      assertTrue(EvalSettings.CATEGORY_PASS_RATE.containsKey(scenario.category()), scenario.id() + " is not in a known category folder: " + EvalSettings.CATEGORY_PASS_RATE.keySet());
      assertTrue(scenario.description() != null && !scenario.description().isBlank(), scenario.id() + " needs a description");
    }
  }

  @TestFactory
  Stream<DynamicTest> everyExpectationIsValid()
  {
    return ScenarioLoader.loadAll().stream().map(scenario -> DynamicTest.dynamicTest(scenario.id(), () -> {
      for (int i = 0; i < scenario.turns().size(); i++)
      {
        Scenario.Expectation expect = scenario.turns().get(i).expect();
        String where = scenario.id() + " turn " + ( i + 1 );

        for (String tool : expect.toolCalled())
        {
          assertTrue(TOOLS.contains(tool), where + ": unknown tool " + tool);
        }

        for (String tool : expect.toolNotCalled())
        {
          assertTrue(TOOLS.contains(tool), where + ": unknown tool " + tool);
        }

        if (expect.numbers() != null)
        {
          assertTrue(ReferenceQueries.exists(expect.numbers().ref()), where + ": no reference query " + expect.numbers().ref());
          assertTrue(Set.of("all", "any").contains(expect.numbers().match()), where + ": match must be all or any");
        }

        for (String ref : expect.mapObjects())
        {
          assertTrue(ReferenceQueries.exists(ref), where + ": no reference query " + ref);
          assertTrue(QueryFactory.create(ReferenceQueries.text(ref)).getResultVars().contains("uri"), where + ": " + ref + " must select ?uri");
          assertTrue(Boolean.TRUE.equals(expect.mapStatement()), where + ": mapObjects needs mapStatement: true");
        }
      }
    }));
  }

  /**
   * Runs every scenario's numbers expectations against the sample data. The
   * sample has the same shape as the SPN graph, so a misspelt column or a
   * where-filter that matches nothing fails here.
   */
  @TestFactory
  Stream<DynamicTest> everyNumbersExpectationFindsValues()
  {
    ReferenceQueries references = new ReferenceQueries(() -> FixtureDataset.fromClasspath(FixtureGraphQueryServiceTest.SAMPLE));

    return ScenarioLoader.loadAll().stream().map(scenario -> DynamicTest.dynamicTest(scenario.id(), () -> {
      for (int i = 0; i < scenario.turns().size(); i++)
      {
        Scenario.NumbersExpectation numbers = scenario.turns().get(i).expect().numbers();

        if (numbers != null)
        {
          ReferenceQueries.Expected expected = references.expected(numbers);

          assertFalse(expected.numbers().isEmpty() && expected.texts().isEmpty(), scenario.id() + " turn " + ( i + 1 ) + ": " + numbers + " finds no values in the sample data");
        }
      }
    }));
  }

  @Test
  public void everyReferenceQueryParses() throws Exception
  {
    try (var files = java.nio.file.Files.list(java.nio.file.Path.of(getClass().getClassLoader().getResource(ReferenceQueries.REFERENCE_ROOT).toURI())))
    {
      List<String> names = files.map(p -> p.getFileName().toString()).filter(n -> n.endsWith(".rq")).map(n -> n.substring(0, n.length() - 3)).toList();

      assertFalse(names.isEmpty());

      for (String name : names)
      {
        QueryFactory.create(ReferenceQueries.text(name));
      }
    }
  }

  @Test
  public void idMustMatchFilePath()
  {
    String yaml = "id: other/name\ndescription: x\nturns:\n  - user: hi\n";

    assertThrows(IllegalArgumentException.class, () -> ScenarioLoader.parse("repro/name", stream(yaml)));
  }

  @Test
  public void unknownKeysAreRejected()
  {
    String yaml = "description: x\nturns:\n  - user: hi\n    expect:\n      mention: [oops]\n";

    assertThrows(IllegalArgumentException.class, () -> ScenarioLoader.parse("repro/name", stream(yaml)));
  }

  @Test
  public void singleToolNameIsAList()
  {
    String yaml = "description: x\nturns:\n  - user: hi\n    expect:\n      toolCalled: query\n";

    Scenario scenario = ScenarioLoader.parse("repro/name", stream(yaml));

    assertEquals(List.of("query"), scenario.turns().get(0).expect().toolCalled());
    assertEquals("repro", scenario.category());
    assertEquals(0.0, scenario.threshold());
  }

  @Test
  public void filterSelectsByGlob()
  {
    List<Scenario> repro = ScenarioLoader.load("repro/*");

    assertFalse(repro.isEmpty());
    assertTrue(repro.stream().allMatch(s -> s.category().equals("repro")));
  }

  private static ByteArrayInputStream stream(String text)
  {
    return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
  }
}
