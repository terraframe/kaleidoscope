package net.geoprism.geoai.explorer.eval.check;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.Test;

import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.service.UngroundedNumbersException;
import net.geoprism.geoai.explorer.eval.data.FixtureDataset;
import net.geoprism.geoai.explorer.eval.data.FixtureGraphQueryServiceTest;
import net.geoprism.geoai.explorer.eval.record.Transcript.AttemptRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.CheckResult;
import net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.ErrorRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.ToolRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.TurnRecord;
import net.geoprism.geoai.explorer.eval.report.EvalReport;
import net.geoprism.geoai.explorer.eval.report.ScenarioResult;
import net.geoprism.geoai.explorer.eval.scenario.Scenario;
import net.geoprism.geoai.explorer.eval.scenario.Scenario.Expectation;
import net.geoprism.geoai.explorer.eval.scenario.Scenario.NumbersExpectation;

/**
 * Scores hand-written transcripts of the known failure types, using the
 * sample data for reference values.
 */
public class ScorerTest
{
  private final ReferenceQueries references = new ReferenceQueries(() -> FixtureDataset.fromClasspath(FixtureGraphQueryServiceTest.SAMPLE));

  private final Scorer           scorer     = new Scorer(references, null);

  // Sample-data values for the study area: day < 65 = 60, day >= 65 = 7,
  // night < 65 = 37, night >= 65 = 8.
  private static final NumbersExpectation FOUR_CATEGORIES = new NumbersExpectation("population-by-category", List.of("dayUnder65", "dayOver65", "nightUnder65", "nightOver65"), null, null, null, null, null);

  @Test
  public void correctAnswerPasses()
  {
    TurnRecord turn = answered("Day < 65: **60**, day >= 65: 7, night < 65: 37, night >= 65: 8", query("SELECT ?x WHERE { ?x ?p ?o }", 1));

    scorer.score(expect(FOUR_CATEGORIES, "query"), turn);

    assertTrue(turn.isPassed(), () -> failures(turn));
    assertNull(Scorer.failureType(turn));
  }

  @Test
  public void wrongNumberFails()
  {
    TurnRecord turn = answered("Day < 65: 60, day >= 65: 7, night < 65: 38, night >= 65: 8", query("SELECT ?x WHERE { ?x ?p ?o }", 1));

    scorer.score(expect(FOUR_CATEGORIES, "query"), turn);

    assertFalse(turn.isPassed());
    assertEquals("numbers:population-by-category", Scorer.failureType(turn));
    assertTrue(check(turn, "numbers:population-by-category").getDetail().contains("37"));
  }

  @Test
  public void matchAnyNeedsOnlyOneValue()
  {
    NumbersExpectation any = new NumbersExpectation("population-by-category", List.of("dayUnder65", "dayTotal"), null, null, null, null, "any");

    TurnRecord turn = answered("There are 67 people in the study area during the day.");

    scorer.score(expect(any), turn);

    assertTrue(turn.isPassed(), () -> failures(turn));
  }

  @Test
  public void whereFilterSelectsRows()
  {
    NumbersExpectation combo = new NumbersExpectation("structures-at-risk-by-scenario", List.of("structureCount"), null, Map.of("scenarioCode", "2"), null, null, null);

    TurnRecord right = answered("1 structure is at risk under the combo plan.");
    TurnRecord wrong = answered("3 structures are at risk under the combo plan.");

    scorer.score(expect(combo), right);
    scorer.score(expect(combo), wrong);

    assertTrue(right.isPassed(), () -> failures(right));
    assertFalse(wrong.isPassed());
  }

  @Test
  public void textColumnsMustBeMentioned()
  {
    NumbersExpectation landUse = new NumbersExpectation("land-use-counts", List.of("parcelCount"), List.of("landUse"), null, 1, null, null);

    TurnRecord right = answered("The most common land use is **Single Family**, with 2 parcels.");
    TurnRecord wrong = answered("The most common land use is Commercial, with 2 parcels.");

    scorer.score(expect(landUse), right);
    scorer.score(expect(landUse), wrong);

    assertTrue(right.isPassed(), () -> failures(right));
    assertFalse(wrong.isPassed());
  }

  @Test
  public void textMatchesIgnoreUnicodeSpacesAndHyphens()
  {
    NumbersExpectation landUse = new NumbersExpectation("land-use-counts", List.of(), List.of("landUse"), null, 1, null, null);

    TurnRecord narrowSpace = answered("The most common land\u2011use is **SINGLE\u202FFAMILY**.");

    scorer.score(expect(landUse), narrowSpace);

    assertTrue(narrowSpace.isPassed(), () -> failures(narrowSpace));
    assertEquals("single-family home", Scorer.normalize("Single\u2011family\u00A0home"));
  }

  @Test
  public void leakedToolCallFails()
  {
    TurnRecord turn = answered("{\"sparql\":\"PREFIX obj: <https://spn.geoprism.net#>\\nSELECT ?s WHERE { ?s ?p ?o }\"}");

    scorer.score(Expectation.NONE, turn);

    assertFalse(turn.isPassed());
    assertEquals("leaked-tool-call", Scorer.failureType(turn));
  }

  @Test
  public void emptyFinalMessageAfterRetriesFails()
  {
    GenericRestException inner = new GenericRestException("AgentCore harness completed without returning a final assistant message (stop reason: max_tokens).");
    GenericRestException outer = new GenericRestException("The chat agent was unable to generate a response.", inner);

    TurnRecord turn = new TurnRecord();
    turn.setIndex(1);
    turn.setUser("How many people are affected by flood scenarios?");
    turn.setError(ErrorRecord.of(outer));

    for (int i = 1; i <= 3; i++)
    {
      AttemptRecord attempt = new AttemptRecord();
      attempt.setNumber(i);
      attempt.setError(ErrorRecord.of(inner));
      turn.getAttempts().add(attempt);
    }

    scorer.score(Expectation.NONE, turn);

    assertFalse(turn.isPassed());
    assertEquals("empty-final-message", Scorer.failureType(turn));
    assertEquals(CheckStatus.WARN, check(turn, "first-attempt").getStatus());
  }

  @Test
  public void leakInRawFinalTextIsClassifiedAsLeak()
  {
    // A leaked call can arrive as the whole final text, so parsing fails and
    // the user sees an error.
    TurnRecord turn = failedWithFinalText("{\"sparql\":\"PREFIX obj: <https://spn.geoprism.net#> SELECT ?s WHERE { ?s ?p ?o }\"}", new NullPointerException("text is null"));

    scorer.score(Expectation.NONE, turn);

    assertFalse(turn.isPassed());
    assertEquals("leaked-tool-call", Scorer.failureType(turn));
  }

  @Test
  public void jsonFinalTextWithoutTextFieldIsFormatInvalid()
  {
    TurnRecord turn = failedWithFinalText("{\"answer\":\"60 people\"}", new NullPointerException("text is null"));

    scorer.score(Expectation.NONE, turn);

    assertEquals("format-invalid", Scorer.failureType(turn));
    assertEquals(CheckStatus.PASS, check(turn, "no-leaked-tool-call").getStatus());
  }

  @Test
  public void validStructuredFinalTextPasses()
  {
    TurnRecord turn = answered("60 people.");
    turn.getAttempts().get(0).setFinalText("{\"text\":\"60 people.\",\"mapIt\":false,\"ambiguous\":false}");

    scorer.score(Expectation.NONE, turn);

    assertTrue(turn.isPassed(), () -> failures(turn));
  }

  @Test
  public void successOnRetryIsFlakyNotFailed()
  {
    TurnRecord turn = answered("There are 60 people.");

    AttemptRecord failed = new AttemptRecord();
    failed.setNumber(1);
    failed.setError(ErrorRecord.of(new GenericRestException("AgentCore harness completed without returning a final assistant message.")));
    turn.getAttempts().add(0, failed);
    turn.getAttempts().get(1).setNumber(2);

    scorer.score(Expectation.NONE, turn);

    assertTrue(turn.isPassed(), () -> failures(turn));
    assertEquals(CheckStatus.WARN, check(turn, "first-attempt").getStatus());
  }

  @Test
  public void ungroundedNumbersAreReported()
  {
    UngroundedNumbersException ungrounded = new UngroundedNumbersException("$312,874,532.40", List.of("312,874,532.40"));

    // Rejected, then answered on the retry: flaky, not failed
    TurnRecord retried = answered("There are 3,668 people.");
    AttemptRecord rejected = new AttemptRecord();
    rejected.setNumber(1);
    rejected.setError(ErrorRecord.of(ungrounded));
    retried.getAttempts().add(0, rejected);
    retried.getAttempts().get(1).setNumber(2);

    scorer.score(Expectation.NONE, retried);

    assertTrue(retried.isPassed(), () -> failures(retried));
    assertEquals(CheckStatus.WARN, check(retried, "grounded-numbers").getStatus());

    // Rejected on every attempt: the user got an error
    TurnRecord failed = failedWithFinalText("### ANSWER\n$312,874,532.40", ungrounded);

    scorer.score(Expectation.NONE, failed);

    assertEquals(CheckStatus.FAIL, check(failed, "grounded-numbers").getStatus());
    assertEquals("ungrounded-numbers", Scorer.failureType(failed));
  }

  @Test
  public void toolChecksUseTheFinalAttempt()
  {
    TurnRecord turn = answered("60 people.");

    scorer.score(expect(null, "query"), turn);

    assertFalse(turn.isPassed());
    assertEquals("tool-called:query", Scorer.failureType(turn));
  }

  @Test
  public void sparqlValidFlagsEmptyResults()
  {
    TurnRecord turn = answered("No structures found.", query("SELECT ?s WHERE { ?s ?p ?o }", 0));

    scorer.score(new Expectation(null, null, null, null, true, null, null), turn);

    assertFalse(turn.isPassed());
    assertTrue(check(turn, "sparql-valid").getDetail().contains("no rows"));
  }

  @Test
  public void sparqlValidOnlyWarnsWhenTheModelRecovered()
  {
    TurnRecord turn = answered("There are 3 structures.", query("SELECT ?s WHERE { ?s ?p ?o }", 0), query("SELECT ?s WHERE { ?s ?p ?o }", 3));

    scorer.score(new Expectation(null, null, null, null, true, null, null), turn);

    assertTrue(turn.isPassed(), () -> failures(turn));
    assertEquals(CheckStatus.WARN, check(turn, "sparql-valid").getStatus());
    assertTrue(check(turn, "sparql-valid").getDetail().contains("no rows"));
  }

  @Test
  public void sparqlValidFailsWhenTheLastQueryFails()
  {
    TurnRecord turn = answered("There are no structures.", query("SELECT ?s WHERE { ?s ?p ?o }", 3), query("SELECT ?s WHERE { ?s ?p ?o }", 0));

    scorer.score(new Expectation(null, null, null, null, true, null, null), turn);

    assertFalse(turn.isPassed());
    assertEquals(CheckStatus.FAIL, check(turn, "sparql-valid").getStatus());
  }

  @Test
  public void ambiguousExpectationChecksTheFlag()
  {
    Expectation shouldAsk = new Expectation(null, null, null, null, null, null, null, null, true);
    Expectation shouldAnswer = new Expectation(null, null, null, null, null, null, null, null, false);

    TurnRecord asked = answered("Several places match Guadalupe. Which one did you mean?");
    asked.setAmbiguous(true);
    asked.setLocation("Guadalupe");

    TurnRecord answeredAnyway = answered("There are 2,341 structures.");
    answeredAnyway.setAmbiguous(false);

    TurnRecord askedNeedlessly = answered("Which flood scenario do you mean?");
    askedNeedlessly.setAmbiguous(true);
    askedNeedlessly.setLocation("Combo plan scenario");

    scorer.score(shouldAsk, asked);
    scorer.score(shouldAsk, answeredAnyway);
    scorer.score(shouldAnswer, askedNeedlessly);

    assertTrue(asked.isPassed(), () -> failures(asked));
    assertFalse(answeredAnyway.isPassed());
    assertEquals("ambiguous", Scorer.failureType(answeredAnyway));
    assertFalse(askedNeedlessly.isPassed());
    assertTrue(check(askedNeedlessly, "ambiguous").getDetail().contains("Combo plan scenario"));
  }

  @Test
  public void emptyColumnsChecksOnlyText()
  {
    NumbersExpectation landUse = new NumbersExpectation("land-use-counts", List.of(), List.of("landUse"), null, 1, null, null);

    TurnRecord turn = answered("The most common land use is **Single Family**.");

    scorer.score(expect(landUse), turn);

    assertTrue(turn.isPassed(), () -> failures(turn));
  }

  @Test
  public void leftOutColumnsTakesEveryNumericColumn()
  {
    NumbersExpectation landUse = new NumbersExpectation("land-use-counts", null, List.of("landUse"), null, 1, null, null);

    TurnRecord turn = answered("The most common land use is **Single Family**.");

    scorer.score(expect(landUse), turn);

    assertFalse(turn.isPassed());
  }

  @Test
  public void orColumnsAcceptsATotalInsteadOfItsParts()
  {
    NumbersExpectation parts = new NumbersExpectation("financial-impact-by-scenario", List.of("structureValue", "contentsValue"), null, Map.of("scenarioCode", "2"), null, null, null, List.of("totalValue"));
    double total = references.expected(parts.alternative()).numbers().get(0);
    double structures = references.expected(new NumbersExpectation("financial-impact-by-scenario", List.of("structureValue"), null, Map.of("scenarioCode", "2"), null, null, null)).numbers().get(0);

    TurnRecord totalOnly = answered(String.format(Locale.ROOT, "The total financial impact is $%,.2f.", total));
    TurnRecord partsOnly = answered(String.format(Locale.ROOT, "Structures are worth $%,.2f.", structures));

    scorer.score(expect(parts), totalOnly);
    scorer.score(expect(parts), partsOnly);

    assertTrue(totalOnly.isPassed(), () -> failures(totalOnly));
    assertFalse(partsOnly.isPassed());
    assertTrue(check(partsOnly, "numbers:financial-impact-by-scenario").getDetail().contains("Or columns [totalValue]"));
  }

  @Test
  public void refusalFails()
  {
    TurnRecord turn = answered("I am unable to assist with that request.");

    scorer.score(Expectation.NONE, turn);

    assertEquals("no-refusal", Scorer.failureType(turn));
  }

  @Test
  public void slowTurnFails()
  {
    TurnRecord turn = answered("60 people.");
    turn.setMillis(10_000);

    scorer.score(new Expectation(null, null, null, null, null, null, 5), turn);

    assertEquals("latency", Scorer.failureType(turn));
  }

  @Test
  public void judgeIsReportedButNotBlocking()
  {
    Scorer judged = new Scorer(references, (question, answer, evidence, rubric) -> new Judge.Verdict(false, "Does not compare with the total"));

    TurnRecord turn = answered("60 people.");

    judged.score(new Expectation(null, null, null, null, null, "Compares with the total", null), turn);

    assertTrue(turn.isPassed());
    assertEquals(CheckStatus.FAIL, check(turn, "judge").getStatus());
  }

  @Test
  public void runAndScenarioResult()
  {
    Scenario scenario = new Scenario("capability/example", "Example", null, null, 3, List.of(new Scenario.Turn("q1", null), new Scenario.Turn("q2", expect(FOUR_CATEGORIES))));

    RunRecord good = run(scenario, 1, answered("hello"), answered("60, 7, 37 and 8"));
    RunRecord bad = run(scenario, 2, answered("hello"), answered("60, 7, 37 and 9"));
    RunRecord skipped = new RunRecord();
    skipped.setScenarioId(scenario.id());
    skipped.setStatus(RunStatus.NOT_RUN);

    scorer.score(scenario, good);
    scorer.score(scenario, bad);

    assertEquals(RunStatus.PASSED, good.getStatus());
    assertEquals(RunStatus.FAILED, bad.getStatus());

    ScenarioResult result = ScenarioResult.of(scenario, List.of(good, bad, skipped));

    assertEquals(2, result.runs());
    assertEquals(1, result.notRun());
    assertEquals(0.5, result.passRate());
    assertEquals(ScenarioResult.Verdict.FAIL, result.verdict());
    assertEquals(2, result.worstTurn());
    assertEquals(List.of(1.0, 0.5), result.turnPassRates());
    assertEquals(Map.of("numbers:population-by-category", 1), result.failureTypes());
  }

  @Test
  public void transcriptsRoundTripThroughJson()
  {
    TurnRecord turn = answered("60 people.", query("SELECT ?s WHERE { ?s ?p ?o }", 4));
    scorer.score(Expectation.NONE, turn);

    RunRecord run = new RunRecord();
    run.setScenarioId("repro/x");
    run.setStatus(RunStatus.PASSED);
    run.getTurns().add(turn);

    String json = EvalReport.JSON.writeValueAsString(run);
    RunRecord copy = EvalReport.JSON.readValue(json, RunRecord.class);

    assertEquals(run, copy);
  }

  // ---------------------------------------------------------------------------

  private static RunRecord run(Scenario scenario, int repetition, TurnRecord... turns)
  {
    RunRecord run = new RunRecord();
    run.setScenarioId(scenario.id());
    run.setRepetition(repetition);

    for (int i = 0; i < turns.length; i++)
    {
      turns[i].setIndex(i + 1);
      run.getTurns().add(turns[i]);
    }

    return run;
  }

  @Test
  public void sectionedAnswerIsFormatValid()
  {
    TurnRecord turn = answered("60 people");
    turn.finalAttempt().setFinalText("## ANSWER\n60 people\n\n## AMBIGUOUS\nfalse\n\n## LOCATION\nnone\n\n## MAP_STATEMENT\nnone");

    scorer.score(Expectation.NONE, turn);

    assertTrue(turn.isPassed());
    assertEquals(CheckStatus.PASS, check(turn, "format-valid").getStatus());
    assertEquals(CheckStatus.PASS, check(turn, "no-reasoning-leak").getStatus());
  }

  @Test
  public void textWithoutAnswerSectionIsFormatInvalid()
  {
    TurnRecord turn = answered("60 people");
    turn.finalAttempt().setFinalText("60 people");

    scorer.score(Expectation.NONE, turn);

    assertFalse(turn.isPassed());
    assertEquals("format-invalid", Scorer.failureType(turn));
  }

  @Test
  public void reasoningBeforeAnswerIsWarned()
  {
    TurnRecord turn = answered("60 people");
    turn.finalAttempt().setFinalText("We must not fabricate numbers. Thus respond.## ANSWER\n60 people\n\n## AMBIGUOUS\nfalse");

    scorer.score(Expectation.NONE, turn);

    assertTrue(turn.isPassed(), "the parser removes the reasoning, so the user never sees it");
    assertEquals(CheckStatus.WARN, check(turn, "no-reasoning-leak").getStatus());
  }

  @Test
  public void unresolvedHandleFails()
  {
    TurnRecord turn = answered("The tallest structure is [Building 12](loc:3).");

    scorer.score(Expectation.NONE, turn);

    assertFalse(turn.isPassed());
    assertEquals("handle-leak", Scorer.failureType(turn));
  }

  @Test
  public void mapStatementExpectation()
  {
    Expectation mappable = new Expectation(null, null, null, null, null, null, null, true);
    Expectation notMappable = new Expectation(null, null, null, null, null, null, null, false);

    TurnRecord without = answered("Scenario A: $5M. Scenario B: $3M.");

    scorer.score(mappable, without);
    assertEquals(CheckStatus.FAIL, check(without, "map-statement").getStatus());

    scorer.score(notMappable, without);
    assertEquals(CheckStatus.PASS, check(without, "map-statement").getStatus());

    TurnRecord with = answered("There are 3 structures.");
    with.setMapStatement("SELECT ?s WHERE { ?s ?p ?o }");

    scorer.score(mappable, with);
    assertEquals(CheckStatus.PASS, check(with, "map-statement").getStatus());

    scorer.score(notMappable, with);
    assertEquals(CheckStatus.FAIL, check(with, "map-statement").getStatus());
  }

  /**
   * The sample has Structure A at risk in both scenarios and Structure B only
   * under No Mitigation, so the difference is B alone.
   */
  @Test
  public void mapObjectsExpectation()
  {
    Expectation difference = new Expectation(null, null, null, null, null, null, null, true, null, List.of("structures-risk-differs-by-scenario"));
    Expectation eitherDirection = new Expectation(null, null, null, null, null, null, null, true, null, List.of("structures-risk-differs-by-scenario", "structures-at-risk-only-without-mitigation"));

    String prefixes = """
        PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
        PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
        PREFIX geo: <http://www.opengis.net/ont/geosparql#>
        PREFIX obj: <https://spn.geoprism.net#>
        """;

    TurnRecord differs = answered("Combo plan protects 1 structure.");
    differs.setMapStatement(prefixes + """
        SELECT DISTINCT ?uri ?type ?code ?label ?wkt
        FROM <https://spn.geoprism.net/spn>
        WHERE {
          ?uri rdf:type obj:Structure .
          BIND(EXISTS { ?a rdf:type obj:FloodScenario ; obj:GeoObject-code "1" ; obj:HasFloodRisk ?uri } AS ?in1)
          BIND(EXISTS { ?b rdf:type obj:FloodScenario ; obj:GeoObject-code "2" ; obj:HasFloodRisk ?uri } AS ?in2)
          FILTER(?in1 != ?in2)
          ?uri obj:GeoObject-code ?code .
          ?uri rdfs:label ?label .
          BIND("Structure" AS ?type)
          OPTIONAL { ?uri geo:hasGeometry ?geometry . ?geometry geo:asWKT ?wkt . }
        }""");

    scorer.score(difference, differs);
    assertEquals(CheckStatus.PASS, check(differs, "map-objects").getStatus());

    TurnRecord bothScenarios = answered("Combo plan protects 1 structure.");
    bothScenarios.setMapStatement(prefixes + """
        SELECT DISTINCT ?uri ?type ?code ?label ?wkt ?scenarioCode
        FROM <https://spn.geoprism.net/spn>
        WHERE {
          ?scenario rdf:type obj:FloodScenario .
          ?scenario obj:GeoObject-code ?scenarioCode .
          ?scenario obj:HasFloodRisk ?uri .
          ?uri rdf:type obj:Structure .
          ?uri obj:GeoObject-code ?code .
          ?uri rdfs:label ?label .
          BIND("Structure" AS ?type)
          OPTIONAL { ?uri geo:hasGeometry ?geometry . ?geometry geo:asWKT ?wkt . }
        }""");

    scorer.score(difference, bothScenarios);
    assertEquals(CheckStatus.FAIL, check(bothScenarios, "map-objects").getStatus());
    assertTrue(check(bothScenarios, "map-objects").getDetail().contains("1 extra"), check(bothScenarios, "map-objects").getDetail());

    TurnRecord protectedOnly = answered("Combo plan protects 1 structure.");
    protectedOnly.setMapStatement(prefixes + """
        SELECT DISTINCT ?uri ?type ?code ?label ?wkt
        FROM <https://spn.geoprism.net/spn>
        WHERE {
          ?a rdf:type obj:FloodScenario . ?a obj:GeoObject-code "1" . ?a obj:HasFloodRisk ?uri .
          ?uri rdf:type obj:Structure .
          FILTER NOT EXISTS { ?b rdf:type obj:FloodScenario . ?b obj:GeoObject-code "2" . ?b obj:HasFloodRisk ?uri . }
          ?uri obj:GeoObject-code ?code .
          ?uri rdfs:label ?label .
          BIND("Structure" AS ?type)
        }""");

    scorer.score(eitherDirection, protectedOnly);
    assertEquals(CheckStatus.PASS, check(protectedOnly, "map-objects").getStatus());

    scorer.score(eitherDirection, bothScenarios);
    assertEquals(CheckStatus.FAIL, check(bothScenarios, "map-objects").getStatus());

    TurnRecord broken = answered("Combo plan protects 1 structure.");
    broken.setMapStatement("SELECT ?uri ?wkt WHERE { ?uri ?p ");

    scorer.score(difference, broken);
    assertEquals(CheckStatus.FAIL, check(broken, "map-objects").getStatus());
  }

  private static TurnRecord answered(String content, ToolRecord... tools)
  {
    AttemptRecord attempt = new AttemptRecord();
    attempt.setNumber(1);
    attempt.setContent(content);
    attempt.getTools().addAll(List.of(tools));

    TurnRecord turn = new TurnRecord();
    turn.setIndex(1);
    turn.setUser("question");
    turn.setContent(content);
    turn.setMillis(1000);
    turn.getAttempts().add(attempt);
    return turn;
  }

  private static TurnRecord failedWithFinalText(String finalText, RuntimeException error)
  {
    AttemptRecord attempt = new AttemptRecord();
    attempt.setNumber(1);
    attempt.setFinalText(finalText);
    attempt.setError(ErrorRecord.of(error));

    TurnRecord turn = new TurnRecord();
    turn.setIndex(1);
    turn.setUser("question");
    turn.setError(ErrorRecord.of(new GenericRestException("The chat agent was unable to generate a response.", error)));
    turn.getAttempts().add(attempt);
    return turn;
  }

  private static ToolRecord query(String statement, int rows)
  {
    ToolRecord tool = new ToolRecord();
    tool.setId("tool-1");
    tool.setName("query");
    tool.setStatement(statement);
    tool.setSuccess(true);
    tool.setRowCount(rows);
    return tool;
  }

  private static Expectation expect(NumbersExpectation numbers, String... tools)
  {
    return new Expectation(List.of(tools), null, null, numbers, null, null, null);
  }

  private static CheckResult check(TurnRecord turn, String name)
  {
    return turn.getChecks().stream().filter(c -> c.getName().equals(name)).findFirst().orElseThrow(() -> new AssertionError("No check " + name + " in " + turn.getChecks()));
  }

  private static String failures(TurnRecord turn)
  {
    return turn.getChecks().stream().filter(c -> c.getStatus() == CheckStatus.FAIL).map(c -> c.getName() + ": " + c.getDetail()).toList().toString();
  }
}
