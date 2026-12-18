/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.eval.section;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.geoprism.geoai.explorer.core.service.ReportTemplateService;
import net.geoprism.geoai.explorer.eval.check.Scorer;
import net.geoprism.geoai.explorer.eval.record.Transcript.AttemptRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.CheckResult;
import net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.ErrorRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.ToolRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.TurnRecord;
import net.geoprism.geoai.explorer.eval.section.FactFixtures.Fixture;
import net.geoprism.geoai.explorer.eval.section.SectionScenario.Expectation;

/**
 * The section checks, on hand-written sections against the real template and
 * fact fixture: a good section passes everything, and each kind of bad
 * section fails the check meant for it and no other.
 */
public class SectionScorerTest
{
  static final String          NED     = "National Economic Development (NED) Analysis";

  static final String          PAR     = "Other Social Effects (OSE): Population at Risk";

  /** A good NED section: every figure is in the facts or worked out from them. */
  static final String          GOOD    = """
      ## National Economic Development (NED) Analysis

      The final array alternatives were evaluated for cost effectiveness, measured as net annual benefits: average annual benefits minus average annual costs (construction plus OMRR&R). Expected annual damages were modeled with HEC-FDA version 2.0. Costs and benefits are at FY2024 price levels over a 50-year period of analysis at a 2.75% discount rate.

      Table 1. Net annual benefits and benefit-cost ratio (BCR) of the final array.

      | Alternative | Average Annual Costs | Average Annual Benefits | Net Annual Benefits | BCR |
      |---|---|---|---|---|
      | 2b – Modified Valley View Plan | $15.3M | $27.4M | $12.1M | 1.8 |
      | 3b – Modified Bypass Plan | $22.6M | $27.2M | $4.6M | 1.2 |
      | 4 – Nonstructural Plan | $10.4M | $8.4M | -$2.0M | 0.8 |
      | 7 – Low Scope Plan | $5.9M | $19.2M | $13.3M | 3.3 |
      | 8b – Combination Plan | $6.8M | $22.4M | $15.6M | 3.3 |

      The Combination Plan (8b) has the highest net annual benefits, $15.6M, with a benefit-cost ratio of 3.3.
      """;

  private static ReportTemplateService templates;

  private static Fixture               fixture;

  private final SectionScorer          scorer  = new SectionScorer(null);

  @BeforeAll
  static void load()
  {
    templates = new ReportTemplateService();
    fixture = FactFixtures.loadAll().get("upper-guadalupe");
  }

  @Test
  public void goodSectionPasses()
  {
    TurnRecord turn = score(ned(Expectation.NONE), GOOD);

    assertTrue(turn.isPassed(), () -> failures(turn));
    assertEquals(CheckStatus.PASS, status(turn, "no-example-numbers"));
    assertEquals(CheckStatus.PASS, status(turn, "numbers-grounded"));
    assertEquals(CheckStatus.PASS, status(turn, "facts-used"));
    assertEquals(CheckStatus.PASS, status(turn, "heading"));
    assertEquals(CheckStatus.PASS, status(turn, "no-questions"));
  }

  @Test
  public void copiedExampleFiguresFailTheirOwnCheck()
  {
    String section = GOOD + "\nNet benefit computations were evaluated at a 2.5% discount rate, and the Valley View Plan costs $14.0M a year (Table 21).\n";

    TurnRecord turn = score(ned(Expectation.NONE), section);

    assertFalse(turn.isPassed());
    assertEquals(CheckStatus.FAIL, status(turn, "no-example-numbers"));
    assertTrue(detail(turn, "no-example-numbers").contains("2.5"));
    assertTrue(detail(turn, "no-example-numbers").contains("14.0"));
    // The example's table number is numbering, not a figure
    assertFalse(detail(turn, "no-example-numbers").contains("21"));
    assertEquals(CheckStatus.PASS, status(turn, "numbers-grounded"));
    assertEquals("no-example-numbers", Scorer.failureType(turn));
  }

  @Test
  public void inventedFiguresFail()
  {
    String section = GOOD + "\nThe Combination Plan would reduce expected annual damages by 64%.\n";

    TurnRecord turn = score(ned(Expectation.NONE), section);

    assertFalse(turn.isPassed());
    assertEquals(CheckStatus.FAIL, status(turn, "numbers-grounded"));
    assertTrue(detail(turn, "numbers-grounded").contains("64"));
    assertEquals(CheckStatus.PASS, status(turn, "no-example-numbers"));
  }

  @Test
  public void notesAreASource()
  {
    SectionScenario scenario = new SectionScenario("capability/x", "x", null, null, null, "PLAN_EVAL", NED, "upper-guadalupe", List.of("alternative-economics"), "The sponsor contributes 35% of the cost.", Expectation.NONE);

    TurnRecord turn = score(scenario, GOOD + "\nThe sponsor contributes 35% of the cost.\n");

    assertEquals(CheckStatus.PASS, status(turn, "numbers-grounded"), () -> detail(turn, "numbers-grounded"));
  }

  @Test
  public void figuresOfFactsNotGivenAreUngrounded()
  {
    // 776 is a fact of the project, but not one assigned to this section
    TurnRecord turn = score(ned(Expectation.NONE), GOOD + "\n776 structures are at flood risk without mitigation.\n");

    assertEquals(CheckStatus.FAIL, status(turn, "numbers-grounded"));
  }

  @Test
  public void unusedFactFails()
  {
    SectionScenario scenario = new SectionScenario("capability/x", "x", null, null, null, "PLAN_EVAL", NED, "upper-guadalupe", List.of("alternative-economics", "financial-impact"), null, Expectation.NONE);

    TurnRecord turn = score(scenario, GOOD);

    assertEquals(CheckStatus.FAIL, status(turn, "facts-used"));
    assertTrue(detail(turn, "facts-used").contains("financial-impact"));
  }

  @Test
  public void factUsedThroughARoundedFigure()
  {
    SectionScenario scenario = new SectionScenario("capability/x", "x", null, null, null, "PLAN_EVAL", NED, "upper-guadalupe", List.of("financial-impact"), null, new Expectation(null, null, null, null, null, null, null, null, null));

    TurnRecord turn = score(scenario, "## " + NED + "\n\nWithout mitigation, $467.6 million of structures and contents are at risk.\n");

    assertEquals(CheckStatus.PASS, status(turn, "facts-used"), () -> detail(turn, "facts-used"));
    assertEquals(CheckStatus.PASS, status(turn, "numbers-grounded"), () -> detail(turn, "numbers-grounded"));
  }

  @Test
  public void valuesAndMentions()
  {
    Expectation expect = new Expectation(List.of(), List.of(15.6, 3.294, 99.0), List.of("Combination Plan", "Valley Water"), List.of("8b", "Alternative 8"), List.of("HEC-FDA"), null, null, null, null);

    TurnRecord turn = score(ned(expect), GOOD);

    assertEquals(CheckStatus.FAIL, status(turn, "values"));
    assertEquals("Missing: 99", detail(turn, "values"));
    assertEquals(CheckStatus.FAIL, status(turn, "mentions"));
    assertEquals("Missing: Valley Water", detail(turn, "mentions"));
    assertEquals(CheckStatus.PASS, status(turn, "mentions-any"));
    assertEquals(CheckStatus.FAIL, status(turn, "not-mentions"));
    // factsUsed: [] turns the check off
    assertNull(check(turn, "facts-used"));
  }

  @Test
  public void missingHeadingFails()
  {
    TurnRecord turn = score(ned(Expectation.NONE), GOOD.replace("## National Economic Development (NED) Analysis", "## NED"));

    assertEquals(CheckStatus.FAIL, status(turn, "heading"));
  }

  @Test
  public void numberedOrBoldHeadingPasses()
  {
    TurnRecord turn = score(ned(Expectation.NONE), GOOD.replace("## National", "### 4.2 **National"));

    assertEquals(CheckStatus.PASS, status(turn, "heading"), () -> detail(turn, "heading"));
  }

  @Test
  public void droppedPreambleWarns()
  {
    TurnRecord turn = turn(GOOD);
    turn.finalAttempt().setFinalText("Here is the section you asked for.\n\n" + GOOD);

    scorer.score(ned(Expectation.NONE), context(ned(Expectation.NONE)), turn);

    assertEquals(CheckStatus.WARN, status(turn, "no-preamble"));
    assertTrue(turn.isPassed());
  }

  @Test
  public void questionsFail()
  {
    TurnRecord turn = score(ned(Expectation.NONE), GOOD + "\nWould you like me to add the price level for each alternative?\n");

    assertEquals(CheckStatus.FAIL, status(turn, "no-questions"));
  }

  @Test
  public void leakedToolInputFails()
  {
    TurnRecord turn = score(ned(Expectation.NONE), "{\"fact\": 3}");

    assertEquals(CheckStatus.FAIL, status(turn, "no-leaked-tool-call"));
    assertEquals(CheckStatus.FAIL, status(turn, "heading"));
  }

  @Test
  public void errorFailsWithoutDataChecks()
  {
    TurnRecord turn = new TurnRecord();
    turn.setIndex(1);
    turn.setError(ErrorRecord.of(new RuntimeException("Unable to generate a section of the report", new TimeoutException("Bedrock timed out"))));

    scorer.score(ned(Expectation.NONE), context(ned(Expectation.NONE)), turn);

    assertFalse(turn.isPassed());
    assertEquals(CheckStatus.FAIL, status(turn, "final-message"));
    assertNull(check(turn, "numbers-grounded"));
    assertEquals("timeout", Scorer.failureType(turn));
  }

  @Test
  public void retriedSectionWarns()
  {
    TurnRecord turn = turn(GOOD);

    AttemptRecord failed = new AttemptRecord();
    failed.setNumber(1);
    failed.setError(ErrorRecord.of(new TimeoutException("Bedrock timed out")));
    turn.getAttempts().add(0, failed);
    turn.getAttempts().get(1).setNumber(2);

    scorer.score(ned(Expectation.NONE), context(ned(Expectation.NONE)), turn);

    assertTrue(turn.isPassed(), () -> failures(turn));
    assertEquals(CheckStatus.WARN, status(turn, "first-attempt"));
  }

  @Test
  public void toolChecksLookAtTheFinalAttempt()
  {
    Expectation expect = new Expectation(List.of(), null, null, null, null, List.of("get_template", "get_fact"), List.of("list_projects"), null, null);

    TurnRecord turn = turn(GOOD);
    turn.finalAttempt().getTools().add(tool("get_fact"));

    scorer.score(ned(expect), context(ned(expect)), turn);

    assertEquals(CheckStatus.FAIL, status(turn, "tool-called:get_template"));
    assertEquals(CheckStatus.PASS, status(turn, "tool-called:get_fact"));
    assertEquals(CheckStatus.PASS, status(turn, "tool-not-called:list_projects"));
  }

  @Test
  public void runPassesWhenItsSectionPasses()
  {
    RunRecord run = new RunRecord();
    run.setStatus(null);
    run.getTurns().add(turn(GOOD));

    scorer.score(ned(Expectation.NONE), context(ned(Expectation.NONE)), run);

    assertEquals(RunStatus.PASSED, run.getStatus());
  }

  /**
   * The population scenario's facts against its section: the example's
   * figures (3,490 people, 130 unhoused persons) are caught. Its 33
   * encampments are not: the template cites 33 CFR, and the template's text
   * is a source.
   */
  @Test
  public void populationExampleFiguresAreCaught()
  {
    SectionScenario scenario = new SectionScenario("capability/x", "x", null, null, null, "PLAN_EVAL", PAR, "upper-guadalupe", List.of("population-at-risk", "structures-at-risk"), null, Expectation.NONE);

    String section = """
        ## Other Social Effects (OSE): Population at Risk

        Under the No mitigation scenario, 2,563 people are at risk during the day and 2,160 at night, in 776 structures. The Combo plan scenario lowers this to 257 people during the day and 107 at night, in 12 structures: 2,306 fewer people during the day.

        The population at risk is approximately 3,490 persons in the 1% ACE floodplain, and there are approximately 33 unhoused encampments and over 130 persons near the channel.
        """;

    TurnRecord turn = score(scenario, section);

    assertEquals(CheckStatus.FAIL, status(turn, "no-example-numbers"));
    assertTrue(detail(turn, "no-example-numbers").contains("3,490"), () -> detail(turn, "no-example-numbers"));
    assertTrue(detail(turn, "no-example-numbers").contains("130"), () -> detail(turn, "no-example-numbers"));
    assertEquals(CheckStatus.PASS, status(turn, "numbers-grounded"), () -> detail(turn, "numbers-grounded"));
  }

  // ---------------------------------------------------------------------------

  private static SectionScenario ned(Expectation expect)
  {
    return new SectionScenario("capability/x", "x", null, null, null, "PLAN_EVAL", NED, "upper-guadalupe", List.of("alternative-economics"), null, expect);
  }

  private static SectionContext context(SectionScenario scenario)
  {
    return SectionContext.of(scenario, templates, fixture);
  }

  private TurnRecord score(SectionScenario scenario, String content)
  {
    TurnRecord turn = turn(content);

    scorer.score(scenario, context(scenario), turn);

    return turn;
  }

  /** A turn that ended in {@code content} on its first attempt. */
  static TurnRecord turn(String content)
  {
    AttemptRecord attempt = new AttemptRecord();
    attempt.setNumber(1);
    attempt.setFinalText(content);
    attempt.setContent(content);

    TurnRecord turn = new TurnRecord();
    turn.setIndex(1);
    turn.setContent(content);
    turn.setMillis(20_000);
    turn.getAttempts().add(attempt);

    return turn;
  }

  private static ToolRecord tool(String name)
  {
    ToolRecord tool = new ToolRecord();
    tool.setName(name);
    tool.setSuccess(true);

    return tool;
  }

  private static CheckResult check(TurnRecord turn, String name)
  {
    return turn.getChecks().stream().filter(c -> c.getName().equals(name)).findFirst().orElse(null);
  }

  private static CheckStatus status(TurnRecord turn, String name)
  {
    CheckResult check = check(turn, name);

    return check == null ? null : check.getStatus();
  }

  private static String detail(TurnRecord turn, String name)
  {
    CheckResult check = check(turn, name);

    return check == null || check.getDetail() == null ? "" : check.getDetail();
  }

  private static String failures(TurnRecord turn)
  {
    return String.valueOf(turn.getChecks().stream().filter(c -> c.getStatus() == CheckStatus.FAIL).map(c -> c.getName() + ": " + c.getDetail()).toList());
  }

  static Map<String, Fixture> fixtures()
  {
    return FactFixtures.loadAll();
  }

  @Test
  public void columnTotalsAddUpEachTableColumn()
  {
    String fact = """
        Value at risk by occupancy:

        | Occupancy | Total |
        | --- | --- |
        | Residential | $320,894,810.38 |
        | Commercial | $88,708,819.61 |
        | Public | **$31,635,334.60** |
        | Industrial | $26,324,696.58 |

        | Plan | Net |
        | --- | --- |
        | 4 | -$2.0M |
        | 7 | $13.3M |
        """;

    // Two figures are a pairwise sum already; only longer columns get a total
    assertEquals("467563661.17", SectionScorer.columnTotals(fact));
  }

  @Test
  public void roundThresholdsAreNotFigures()
  {
    String prose = SectionScorer.prose("Both have BCRs above 3.0, the other below 1.0; more than 90% fewer people, over 2,563 people.");

    assertFalse(prose.contains("3.0"), prose);
    assertFalse(prose.contains("1.0"), prose);
    assertFalse(prose.contains("90"), prose);
    assertTrue(prose.contains("2,563"), "a precise bound is still a figure: " + prose);
  }
}
