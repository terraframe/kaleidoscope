/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.eval.section;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.geoprism.geoai.explorer.core.entity.Fact;
import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.model.SectionData;
import net.geoprism.geoai.explorer.core.service.HarnessTraceListener.RoundTrace;
import net.geoprism.geoai.explorer.core.service.HarnessTraceListener.ToolCallTrace;
import net.geoprism.geoai.explorer.core.service.HarnessTraceListener.ToolExecutionTrace;
import net.geoprism.geoai.explorer.core.service.ReportService;
import net.geoprism.geoai.explorer.core.service.ReportTemplateService;
import net.geoprism.geoai.explorer.eval.EvalSettings;
import net.geoprism.geoai.explorer.eval.record.TraceRecorder;
import net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.TurnRecord;
import net.geoprism.geoai.explorer.eval.report.EvalReport;
import net.geoprism.geoai.explorer.eval.report.ScenarioResult;
import net.geoprism.geoai.explorer.eval.run.Budget;
import net.geoprism.geoai.explorer.eval.run.ModelPricing;
import net.geoprism.geoai.explorer.eval.section.FactFixtures.Fixture;
import net.geoprism.geoai.explorer.eval.section.FactFixtures.Seeded;
import net.geoprism.geoai.explorer.eval.section.SectionScenario.Expectation;

/**
 * Drives the runner, recorder, scorer and report end to end with a stub
 * report service that emits the same trace events as BedrockService, as
 * ReportService's retries would.
 */
public class SectionRunnerTest
{
  enum Behaviour {
    /** Writes the section on the first harness call. */
    GOOD,
    /** The first harness call times out; the retry writes the section. */
    FLAKY,
    /** Every harness call times out, and the section fails. */
    BROKEN
  }

  static class StubReports extends ReportService
  {
    private final TraceRecorder recorder;

    private final Behaviour     behaviour;

    final List<SectionData>     requests = new ArrayList<>();

    StubReports(TraceRecorder recorder, Behaviour behaviour)
    {
      this.recorder = recorder;
      this.behaviour = behaviour;
    }

    @Override
    public String generateSection(String sessionId, SectionData data)
    {
      requests.add(data);

      int failures = switch (behaviour)
      {
        case GOOD -> 0;
        case FLAKY -> 1;
        case BROKEN -> 3;
      };

      for (int i = 0; i < failures; i++)
      {
        recorder.onInvocationStart(sessionId, 1);
        recorder.onRound(new RoundTrace(0, "tool_use", "", 0, List.of(new ToolCallTrace("t0", "get_template", "{\"template\":\"PLAN_EVAL\"}")), 1000, 10, null, null, 1));
        recorder.onInvocationEnd(null, new TimeoutException("Bedrock timed out"));
      }

      if (behaviour == Behaviour.BROKEN)
      {
        throw new GenericRestException("Unable to generate a section of the report", new TimeoutException("Bedrock timed out"));
      }

      recorder.onInvocationStart(sessionId, 1);
      recorder.onRound(new RoundTrace(0, "tool_use", "", 0, List.of(new ToolCallTrace("t1", "get_template", "{\"template\":\"PLAN_EVAL\"}"), new ToolCallTrace("t2", "get_fact", "{\"fact\":" + data.getFactIds().get(0) + "}")), 1000, 20, null, null, 1));
      recorder.onToolExecuted(new ToolExecutionTrace("t1", "get_template", "{\"template\":\"PLAN_EVAL\"}", true, null, "{}", 1));
      recorder.onToolExecuted(new ToolExecutionTrace("t2", "get_fact", "{\"fact\":1}", true, null, "{}", 1));

      // The writer's raw text, with the preamble BedrockService drops
      String raw = "Here is the section.\n\n" + SectionScorerTest.GOOD;

      recorder.onRound(new RoundTrace(1, "end_turn", raw, 0, List.of(), 2000, 500, null, null, 1));
      recorder.onInvocationEnd(raw, null);

      return SectionScorerTest.GOOD;
    }
  }

  private static final ModelPricing PRICING = ModelPricing.forModel(EvalSettings.DEFAULT_MODEL_ID);

  @Test
  public void goodSectionPassesAndIsRecorded(@TempDir Path output)
  {
    TraceRecorder recorder = new TraceRecorder();
    StubReports reports = new StubReports(recorder, Behaviour.GOOD);
    Budget budget = new Budget(PRICING);
    SectionScenario scenario = scenario(Expectation.NONE);

    SectionRunner runner = new SectionRunner(reports, recorder, new SectionScorer(null), budget, EvalSettings.DEFAULT_MODEL_ID);

    RunRecord run = runner.runOnce(scenario, context(scenario), seeded(), 1);

    TurnRecord turn = run.getTurns().get(0);

    assertEquals(RunStatus.PASSED, run.getStatus(), () -> String.valueOf(turn.getChecks()));
    assertEquals(1, turn.getAttempts().size());
    assertEquals(SectionScorerTest.GOOD, turn.finalAttempt().getContent());
    assertEquals(2, turn.finalAttempt().getTools().size());
    assertEquals(CheckStatus.WARN, status(turn, "no-preamble"));
    assertTrue(budget.inputTokens() > 0);

    // The request is the scenario's, with the seeded ids
    SectionData request = reports.requests.get(0);
    assertEquals("PLAN_EVAL", request.getTemplateId());
    assertEquals(7L, request.getProjectId());
    assertEquals(List.of(42L), request.getFactIds());
    assertEquals(SectionScorerTest.NED, request.getName());

    // A saved run reads back and re-scores to the same result
    EvalReport report = new EvalReport(output, EvalSettings.DEFAULT_MODEL_ID, "live-report");
    report.writeRun(run);

    RunRecord saved = EvalReport.readRuns(report.directory()).get(0);
    saved.setStatus(null);
    new SectionScorer(null).score(scenario, context(scenario), saved);

    assertEquals(RunStatus.PASSED, saved.getStatus());
  }

  @Test
  public void retriedSectionPassesWithAWarning()
  {
    TraceRecorder recorder = new TraceRecorder();
    SectionScenario scenario = scenario(Expectation.NONE);

    SectionRunner runner = new SectionRunner(new StubReports(recorder, Behaviour.FLAKY), recorder, new SectionScorer(null), new Budget(PRICING), EvalSettings.DEFAULT_MODEL_ID);

    RunRecord run = runner.runOnce(scenario, context(scenario), seeded(), 1);
    TurnRecord turn = run.getTurns().get(0);

    assertEquals(RunStatus.PASSED, run.getStatus(), () -> String.valueOf(turn.getChecks()));
    assertEquals(2, turn.getAttempts().size());
    assertNotNull(turn.getAttempts().get(0).getError());
    assertNull(turn.finalAttempt().getError());
    assertEquals(CheckStatus.WARN, status(turn, "first-attempt"));
  }

  @Test
  public void failedSectionStopsAGatedScenarioEarly()
  {
    TraceRecorder recorder = new TraceRecorder();
    SectionScenario scenario = scenario(Expectation.NONE);

    SectionRunner runner = new SectionRunner(new StubReports(recorder, Behaviour.BROKEN), recorder, new SectionScorer(null), new Budget(PRICING), EvalSettings.DEFAULT_MODEL_ID);

    List<RunRecord> runs = runner.run(scenario, context(scenario), seeded());

    // A capability scenario allows no failure in 5 runs at 90%
    assertEquals(scenario.repetitionCount(), runs.size());
    assertEquals(RunStatus.FAILED, runs.get(0).getStatus());
    assertEquals(3, runs.get(0).getTurns().get(0).getAttempts().size());
    assertTrue(runs.stream().skip(1).allMatch(r -> r.getStatus() == RunStatus.NOT_RUN));

    ScenarioResult result = ScenarioResult.of(scenario.id(), scenario.category(), scenario.description(), scenario.threshold(), scenario.reportOnly(), 1, runs, PRICING);

    assertEquals(ScenarioResult.Verdict.FAIL, result.verdict());
    assertEquals(Map.of("timeout", 1), result.failureTypes());
  }

  // ---------------------------------------------------------------------------

  private static SectionScenario scenario(Expectation expect)
  {
    return new SectionScenario("capability/stub", "stub", null, null, null, "PLAN_EVAL", SectionScorerTest.NED, "upper-guadalupe", List.of("alternative-economics"), null, expect);
  }

  private static SectionContext context(SectionScenario scenario)
  {
    return SectionContext.of(scenario, new ReportTemplateService(), FactFixtures.loadAll().get("upper-guadalupe"));
  }

  /** The fixture as if saved: project 7, the economics fact as 42. */
  private static Seeded seeded()
  {
    Fixture fixture = FactFixtures.loadAll().get("upper-guadalupe");

    Map<String, Fact> facts = new LinkedHashMap<>();
    facts.put("alternative-economics", Fact.builder().id(42L).name("economics").build());

    return new Seeded(fixture, 7L, facts);
  }

  private static CheckStatus status(TurnRecord turn, String name)
  {
    return turn.getChecks().stream().filter(c -> c.getName().equals(name)).map(c -> c.getStatus()).findFirst().orElse(null);
  }
}
