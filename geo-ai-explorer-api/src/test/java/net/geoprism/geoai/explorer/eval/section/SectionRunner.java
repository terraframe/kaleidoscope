/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.eval.section;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.geoprism.geoai.explorer.core.model.SectionData;
import net.geoprism.geoai.explorer.core.service.ReportService;
import net.geoprism.geoai.explorer.eval.EvalSettings;
import net.geoprism.geoai.explorer.eval.record.TraceRecorder;
import net.geoprism.geoai.explorer.eval.record.Transcript.AttemptRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.ErrorRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.TurnRecord;
import net.geoprism.geoai.explorer.eval.run.Budget;
import net.geoprism.geoai.explorer.eval.section.FactFixtures.Seeded;

/**
 * Runs section scenarios against the real section writer, as a report does:
 * through {@link ReportService#generateSection}, retries included. A run is
 * one section, recorded as a run with a single turn so that it fits the
 * chat evaluation's transcripts and report.
 *
 * <p>
 * Runs of a gated scenario are sequential so that it can stop early once its
 * threshold is out of reach. A report-only scenario never stops early, so its
 * runs can go in parallel. See {@link #tasks}.
 */
public class SectionRunner
{
  private static final Logger log = LoggerFactory.getLogger(SectionRunner.class);

  private final ReportService reports;

  private final TraceRecorder recorder;

  private final SectionScorer scorer;

  private final Budget        budget;

  private final String        modelId;

  public SectionRunner(ReportService reports, TraceRecorder recorder, SectionScorer scorer, Budget budget, String modelId)
  {
    this.reports = reports;
    this.recorder = recorder;
    this.scorer = scorer;
    this.budget = budget;
    this.modelId = modelId;
  }

  /**
   * Runs a scenario {@link SectionScenario#repetitionCount()} times. Runs that
   * the budget or the time limit prevent are recorded as NOT_RUN, and so are
   * the runs left once the scenario can no longer reach its threshold.
   */
  public List<RunRecord> run(SectionScenario scenario, SectionContext context, Seeded facts)
  {
    long deadline = System.currentTimeMillis() + EvalSettings.MAX_SCENARIO_MINUTES * 60_000L;

    int repetitions = scenario.repetitionCount();
    int allowedFailures = allowedFailures(scenario.threshold(), repetitions);
    int failures = 0;

    List<RunRecord> runs = new ArrayList<>();

    for (int repetition = 1; repetition <= repetitions; repetition++)
    {
      if (!scenario.reportOnly() && failures > allowedFailures)
      {
        runs.add(notRun(scenario, repetition, "Stopped early: " + failures + " failed run(s) already put the scenario below its threshold"));
      }
      else if (budget.exhausted())
      {
        runs.add(notRun(scenario, repetition, "Cost limit reached ($" + EvalSettings.MAX_COST_USD + ")"));
      }
      else if (System.currentTimeMillis() > deadline)
      {
        runs.add(notRun(scenario, repetition, "Scenario time limit reached (" + EvalSettings.MAX_SCENARIO_MINUTES + " min)"));
      }
      else
      {
        RunRecord run = runOnce(scenario, context, facts, repetition);

        if (run.getStatus() == RunStatus.FAILED)
        {
          failures++;
        }

        runs.add(run);
      }
    }

    return runs;
  }

  /**
   * The work for a scenario, as tasks that can run in parallel with any
   * other: one task for all runs of a gated scenario (so it can stop early),
   * one per run of a report-only scenario. Concatenating the tasks' results
   * in order gives the scenario's runs.
   */
  public List<Callable<List<RunRecord>>> tasks(SectionScenario scenario, SectionContext context, Seeded facts)
  {
    if (!scenario.reportOnly())
    {
      return List.of(() -> run(scenario, context, facts));
    }

    List<Callable<List<RunRecord>>> tasks = new ArrayList<>();

    for (int repetition = 1; repetition <= scenario.repetitionCount(); repetition++)
    {
      int number = repetition;

      tasks.add(() -> List.of(budget.exhausted() ? notRun(scenario, number, "Cost limit reached ($" + EvalSettings.MAX_COST_USD + ")") : runOnce(scenario, context, facts, number)));
    }

    return tasks;
  }

  /**
   * How many of {@code repetitions} runs can fail with the pass rate still at
   * or above {@code threshold}.
   */
  static int allowedFailures(double threshold, int repetitions)
  {
    int needed = (int) Math.ceil(threshold * repetitions - 1e-9);

    return Math.max(0, repetitions - needed);
  }

  public RunRecord runOnce(SectionScenario scenario, SectionContext context, Seeded facts, int repetition)
  {
    RunRecord run = new RunRecord();
    run.setScenarioId(scenario.id());
    run.setRepetition(repetition);
    run.setModelId(modelId);
    run.setStartedAt(Instant.now().toString());

    // A report's id, which every section of it shares. BedrockService only
    // logs it: every section runs in a fresh harness session.
    run.setSessionId("llm-eval-report-" + UUID.randomUUID());

    SectionData data = SectionData.builder() //
        .templateId(scenario.template()) //
        .projectId(facts.projectId()) //
        .name(scenario.section()) //
        .factIds(facts.ids(scenario.use())) //
        .notes(scenario.notes()) //
        .build();

    TurnRecord turn = new TurnRecord();
    turn.setIndex(1);
    turn.setUser(scenario.describeRequest());

    log.info("Running {} #{} (report {})", scenario.id(), repetition, run.getSessionId());

    recorder.beginTurn(turn);

    long start = System.currentTimeMillis();

    try
    {
      String section = reports.generateSection(run.getSessionId(), data);

      turn.setContent(section);
    }
    catch (RuntimeException e)
    {
      turn.setError(ErrorRecord.of(e));
    }
    finally
    {
      recorder.endTurn();
      turn.setMillis(System.currentTimeMillis() - start);
    }

    /*
     * The chat path reports its answer to the recorder; the section writer
     * doesn't, so the attempt whose section the user got is filled in here.
     * A section that came back means its harness call didn't fail.
     */
    AttemptRecord last = turn.finalAttempt();

    if (last != null && turn.getError() == null)
    {
      last.setContent(turn.getContent());
      last.setError(null);
    }

    budget.add(turn.usage());

    run.getTurns().add(turn);
    run.setMillis(turn.getMillis());

    log.info("  {} #{}: {} in {} ms, {} attempt(s)", scenario.id(), repetition, turn.getError() == null ? "written" : "error", turn.getMillis(), turn.getAttempts().size());

    scorer.score(scenario, context, run);

    return run;
  }

  private RunRecord notRun(SectionScenario scenario, int repetition, String reason)
  {
    RunRecord run = new RunRecord();
    run.setScenarioId(scenario.id());
    run.setRepetition(repetition);
    run.setModelId(modelId);
    run.setStatus(RunStatus.NOT_RUN);
    run.setNotRunReason(reason);

    return run;
  }
}
