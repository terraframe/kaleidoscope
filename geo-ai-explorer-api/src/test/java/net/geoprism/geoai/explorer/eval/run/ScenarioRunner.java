package net.geoprism.geoai.explorer.eval.run;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.geoprism.geoai.explorer.core.model.HistoryMessage;
import net.geoprism.geoai.explorer.core.model.HistoryMessageType;
import net.geoprism.geoai.explorer.core.model.Message;
import net.geoprism.geoai.explorer.core.service.ChatService;
import net.geoprism.geoai.explorer.eval.EvalSettings;
import net.geoprism.geoai.explorer.eval.check.Scorer;
import net.geoprism.geoai.explorer.eval.record.TraceRecorder;
import net.geoprism.geoai.explorer.eval.record.Transcript.ErrorRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.TurnRecord;
import net.geoprism.geoai.explorer.eval.scenario.Scenario;

/**
 * Runs scenarios against the real chat stack, as the UI does: every turn is
 * sent with the conversation so far as history, so the model's real earlier
 * answers become the history for later turns. A pinned turn (one with an
 * {@code assistant} reply in the scenario) goes into the history without
 * calling the model.
 *
 * <p>
 * Runs of a gated scenario are sequential so that it can stop early once its
 * threshold is out of reach. A report-only scenario never stops early, so its
 * runs can go in parallel. See {@link #tasks}.
 */
public class ScenarioRunner
{
  private static final Logger log = LoggerFactory.getLogger(ScenarioRunner.class);

  private final ChatService   chat;

  private final TraceRecorder recorder;

  private final Scorer        scorer;

  private final Budget        budget;

  private final String        modelId;

  public ScenarioRunner(ChatService chat, TraceRecorder recorder, Scorer scorer, Budget budget, String modelId)
  {
    this.chat = chat;
    this.recorder = recorder;
    this.scorer = scorer;
    this.budget = budget;
    this.modelId = modelId;
  }

  /**
   * Runs a scenario {@link Scenario#repetitionCount()} times. Runs that the
   * budget or the time limit prevent are recorded as NOT_RUN, and so are the
   * runs left once the scenario can no longer reach its threshold.
   */
  public List<RunRecord> run(Scenario scenario)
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
        RunRecord run = runOnce(scenario, repetition);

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
  public List<Callable<List<RunRecord>>> tasks(Scenario scenario)
  {
    if (!scenario.reportOnly())
    {
      return List.of(() -> run(scenario));
    }

    List<Callable<List<RunRecord>>> tasks = new ArrayList<>();

    for (int repetition = 1; repetition <= scenario.repetitionCount(); repetition++)
    {
      int number = repetition;

      tasks.add(() -> List.of(budget.exhausted() ? notRun(scenario, number, "Cost limit reached ($" + EvalSettings.MAX_COST_USD + ")") : runOnce(scenario, number)));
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

  public RunRecord runOnce(Scenario scenario, int repetition)
  {
    RunRecord run = new RunRecord();
    run.setScenarioId(scenario.id());
    run.setRepetition(repetition);
    run.setModelId(modelId);
    run.setStartedAt(Instant.now().toString());

    // The conversation's ID, as the browser would hold it. BedrockService only
    // logs it: every turn runs in a fresh harness session.
    run.setSessionId("llm-eval-" + UUID.randomUUID());

    long start = System.currentTimeMillis();

    log.info("Running {} #{} (conversation {})", scenario.id(), repetition, run.getSessionId());

    List<HistoryMessage> history = new ArrayList<>();

    for (int i = 0; i < scenario.turns().size(); i++)
    {
      Scenario.Turn script = scenario.turns().get(i);

      TurnRecord turn = new TurnRecord();
      turn.setIndex(i + 1);
      turn.setUser(script.user());

      if (script.pinned())
      {
        turn.setPinned(true);
        turn.setContent(script.assistant());

        history.add(new HistoryMessage(HistoryMessageType.USER, script.user()));
        history.add(new HistoryMessage(HistoryMessageType.AI, script.assistant()));

        run.getTurns().add(turn);

        continue;
      }

      recorder.beginTurn(turn);

      long turnStart = System.currentTimeMillis();

      try
      {
        Message message = chat.prompt(run.getSessionId(), List.copyOf(history), script.user());

        turn.setContent(message.getContent());
        turn.setMappable(message.getMappable());
        turn.setAmbiguous(message.getAmbiguous());
        turn.setLocation(message.getLocation());
        turn.setMapStatement(message.getMapStatement());
      }
      catch (RuntimeException e)
      {
        turn.setError(ErrorRecord.of(e));
      }
      finally
      {
        recorder.endTurn();
        turn.setMillis(System.currentTimeMillis() - turnStart);
      }

      // As in the UI: the user's message stays in the conversation; an error
      // reply doesn't.
      history.add(new HistoryMessage(HistoryMessageType.USER, script.user()));

      if (turn.getError() == null)
      {
        history.add(new HistoryMessage(HistoryMessageType.AI, turn.getContent()));
      }

      budget.add(turn.usage());

      run.getTurns().add(turn);

      log.info("  {} #{} turn {}/{}: {} in {} ms, {} attempt(s)", scenario.id(), repetition, i + 1, scenario.turns().size(), turn.getError() == null ? "answered" : "error", turn.getMillis(), turn.getAttempts().size());
    }

    run.setMillis(System.currentTimeMillis() - start);

    scorer.score(scenario, run);

    return run;
  }

  private RunRecord notRun(Scenario scenario, int repetition, String reason)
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
