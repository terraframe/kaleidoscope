package net.geoprism.geoai.explorer.eval.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.model.HistoryMessage;
import net.geoprism.geoai.explorer.core.model.HistoryMessageType;
import net.geoprism.geoai.explorer.core.model.Message;
import net.geoprism.geoai.explorer.core.service.ChatService;
import net.geoprism.geoai.explorer.core.service.HarnessTraceListener.RoundTrace;
import net.geoprism.geoai.explorer.core.service.HarnessTraceListener.ToolCallTrace;
import net.geoprism.geoai.explorer.core.service.HarnessTraceListener.ToolExecutionTrace;
import net.geoprism.geoai.explorer.eval.check.ReferenceQueries;
import net.geoprism.geoai.explorer.eval.check.Scorer;
import net.geoprism.geoai.explorer.eval.data.FixtureDataset;
import net.geoprism.geoai.explorer.eval.data.FixtureGraphQueryServiceTest;
import net.geoprism.geoai.explorer.eval.record.TraceRecorder;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunStatus;
import net.geoprism.geoai.explorer.eval.report.EvalReport;
import net.geoprism.geoai.explorer.eval.report.ScenarioResult;
import net.geoprism.geoai.explorer.eval.scenario.Scenario;
import net.geoprism.geoai.explorer.eval.scenario.Scenario.Expectation;
import net.geoprism.geoai.explorer.eval.scenario.Scenario.NumbersExpectation;

/**
 * Drives the runner, recorder, scorer, report and replay end to end with a
 * stub chat service that emits the same trace events as BedrockService.
 */
public class ScenarioRunnerTest
{
  /**
   * Answers turn 1 correctly. Answers turn 2 correctly on odd sessions; on
   * even sessions it fails twice with an empty final message, then succeeds
   * on the third attempt, as ChatService's retries would.
   */
  static class StubChat extends ChatService
  {
    private final TraceRecorder recorder;

    private final List<String>  sessions = new ArrayList<>();

    /** The history sent with each prompt, in order. */
    final List<List<HistoryMessage>> histories = new ArrayList<>();

    StubChat(TraceRecorder recorder)
    {
      this.recorder = recorder;
    }

    @Override
    public Message prompt(String sessionId, List<HistoryMessage> history, String inputText)
    {
      histories.add(history);

      if (!sessions.contains(sessionId))
      {
        sessions.add(sessionId);
      }

      boolean flaky = sessions.indexOf(sessionId) % 2 == 1;

      if (inputText.startsWith("How many structures"))
      {
        return answer("There are 3 structures in the study area.", true);
      }

      if (flaky)
      {
        for (int i = 0; i < 2; i++)
        {
          recorder.onInvocationStart(sessionId, 1);
          recorder.onRound(new RoundTrace(0, "max_tokens", "", 0, List.of(), 10, 10, null, null, 1));

          GenericRestException error = new GenericRestException("AgentCore harness completed without returning a final assistant message (stop reason: max_tokens).");
          recorder.onInvocationEnd(null, error);
          recorder.onPromptFailure(error);
        }
      }

      return answer("Day under 65: 60. Day over 65: 7.", true);
    }

    private Message answer(String content, boolean useTool)
    {
      recorder.onInvocationStart("session", 1);

      if (useTool)
      {
        recorder.onRound(new RoundTrace(0, "tool_use", "", 0, List.of(new ToolCallTrace("t1", "query", "{\"sparql\":\"SELECT\"}")), 100, 10, null, null, 1));
        recorder.onToolExecuted(new ToolExecutionTrace("t1", "query", "{\"sparql\":\"SELECT\"}", true, "SELECT ?x WHERE { ?x ?p ?o }", "[{\"x\":1}]", 1));
      }

      String finalText = "## ANSWER\n" + content + "\n\n## AMBIGUOUS\nfalse\n\n## LOCATION\nnone\n\n## MAP_STATEMENT\nnone";

      recorder.onRound(new RoundTrace(1, "end_turn", finalText, 0, List.of(), 100, 10, null, null, 1));
      recorder.onInvocationEnd(finalText, null);

      Message message = new Message();
      message.setContent(content);
      recorder.onPromptSuccess(message);

      return message;
    }
  }

  @Test
  public void runScoreReportAndReplay(@TempDir Path output)
  {
    TraceRecorder recorder = new TraceRecorder();
    Scorer scorer = new Scorer(new ReferenceQueries(() -> FixtureDataset.fromClasspath(FixtureGraphQueryServiceTest.SAMPLE)), null);
    Budget budget = new Budget(1.0, ModelPricing.flat(1.0, 1.0));

    Scenario scenario = new Scenario("capability/stub", "Stub scenario", List.of(), 0.75, 4, List.of( //
        new Scenario.Turn("How many structures are in study area 1?", new Expectation(List.of("query"), null, null, new NumbersExpectation("structure-count-in-study-area", List.of("structureCount"), null, null, null, null, null), null, null, null)), //
        new Scenario.Turn("Population by age during the day?", new Expectation(List.of("query"), null, null, new NumbersExpectation("population-by-category", List.of("dayUnder65", "dayOver65"), null, null, null, null, null), null, null, null))));

    StubChat chat = new StubChat(recorder);
    ScenarioRunner runner = new ScenarioRunner(chat, recorder, scorer, budget, "stub-model");

    List<RunRecord> runs = runner.run(scenario);

    assertEquals(4, runs.size());

    // Every turn after the first is sent the conversation so far.
    assertEquals(List.of(), chat.histories.get(0));
    assertEquals(List.of(new HistoryMessage(HistoryMessageType.USER, "How many structures are in study area 1?"), new HistoryMessage(HistoryMessageType.AI, "There are 3 structures in the study area.")), chat.histories.get(1));
    assertTrue(runs.stream().allMatch(r -> r.getStatus() == RunStatus.PASSED), "retried turns still pass");
    assertEquals(3, runs.get(1).getTurns().get(1).getAttempts().size());
    assertTrue(budget.inputTokens() > 0);

    ScenarioResult result = ScenarioResult.of(scenario, runs);

    assertEquals(ScenarioResult.Verdict.PASS, result.verdict());
    assertEquals(2, result.flakyTurns());

    EvalReport report = new EvalReport(output, "stub-model", "live");
    runs.forEach(report::writeRun);
    report.add(result);
    report.writeSummary();

    assertTrue(Files.isRegularFile(report.directory().resolve("summary.md")));
    assertTrue(Files.isRegularFile(report.directory().resolve("summary.html")));
    assertTrue(Files.isRegularFile(report.directory().resolve("runs/capability/stub/1.json")));

    // Replay: read the transcripts back and re-score them with the same result.
    List<RunRecord> replayed = EvalReport.readRuns(report.directory());

    replayed.forEach(run -> scorer.score(scenario, run));

    assertEquals(result, ScenarioResult.of(scenario, replayed));
  }

  @Test
  public void budgetStopsNewRuns()
  {
    TraceRecorder recorder = new TraceRecorder();
    Scorer scorer = new Scorer(null, null);

    // $1 per million tokens and a $0.0001 limit: the first run's tokens use it up.
    Budget budget = new Budget(0.0001, ModelPricing.flat(1.0, 1.0));

    Scenario scenario = new Scenario("capability/stub", "Stub scenario", List.of(), null, 3, List.of(new Scenario.Turn("How many structures?", null)));

    List<RunRecord> runs = new ScenarioRunner(new StubChat(recorder), recorder, scorer, budget, "stub-model").run(scenario);

    assertEquals(RunStatus.PASSED, runs.get(0).getStatus());
    assertEquals(RunStatus.NOT_RUN, runs.get(1).getStatus());
    assertEquals(RunStatus.NOT_RUN, runs.get(2).getStatus());
  }

  @Test
  public void pinnedTurnsAreHistoryOnly()
  {
    TraceRecorder recorder = new TraceRecorder();
    StubChat chat = new StubChat(recorder);

    Scenario scenario = new Scenario("repro/pinned", "Pinned", List.of(), null, 1, List.of( //
        new Scenario.Turn("What flood scenarios are available?", "No mitigation and Combo plan.", null), //
        new Scenario.Turn("How many structures are at risk?", null)));

    List<RunRecord> runs = new ScenarioRunner(chat, recorder, new Scorer(null, null), new Budget(ModelPricing.flat(1.0, 1.0)), "stub-model").run(scenario);

    assertEquals(1, chat.histories.size(), "only the live turn calls the model");
    assertEquals(List.of(new HistoryMessage(HistoryMessageType.USER, "What flood scenarios are available?"), new HistoryMessage(HistoryMessageType.AI, "No mitigation and Combo plan.")), chat.histories.get(0));

    RunRecord run = runs.get(0);

    assertEquals(RunStatus.PASSED, run.getStatus());
    assertTrue(run.getTurns().get(0).isPinned());
    assertTrue(run.getTurns().get(0).getChecks().isEmpty());
    assertTrue(run.getTurns().get(0).getAttempts().isEmpty());
  }

  @Test
  public void stopsOnceThresholdIsOutOfReach()
  {
    TraceRecorder recorder = new TraceRecorder();
    StubChat chat = new StubChat(recorder);

    // The stub never mentions "Upper Guadalupe", so every run fails.
    Scenario scenario = new Scenario("demo/stub", "Stub", List.of(), null, 5, List.of( //
        new Scenario.Turn("How many structures?", new Expectation(null, null, List.of("Upper Guadalupe"), null, null, null, null))));

    List<RunRecord> runs = new ScenarioRunner(chat, recorder, new Scorer(null, null), new Budget(ModelPricing.flat(1.0, 1.0)), "stub-model").run(scenario);

    assertEquals(1, chat.histories.size(), "a demo scenario needs every run to pass, so one failure decides it");
    assertEquals(RunStatus.FAILED, runs.get(0).getStatus());
    assertTrue(runs.subList(1, 5).stream().allMatch(r -> r.getStatus() == RunStatus.NOT_RUN));
    assertEquals(ScenarioResult.Verdict.FAIL, ScenarioResult.of(scenario, runs).verdict());
  }

  @Test
  public void allowedFailures()
  {
    assertEquals(0, ScenarioRunner.allowedFailures(1.0, 5));
    assertEquals(0, ScenarioRunner.allowedFailures(0.9, 5));
    assertEquals(1, ScenarioRunner.allowedFailures(0.75, 4));
    assertEquals(1, ScenarioRunner.allowedFailures(0.8, 5));
    assertEquals(3, ScenarioRunner.allowedFailures(0.0, 3));
  }

  @Test
  public void reportOnlyRunsAreSeparateTasks() throws Exception
  {
    TraceRecorder recorder = new TraceRecorder();
    ScenarioRunner runner = new ScenarioRunner(new StubChat(recorder), recorder, new Scorer(null, null), new Budget(ModelPricing.flat(1.0, 1.0)), "stub-model");

    Scenario reportOnly = new Scenario("stress/stub", "Stub", List.of(), null, 3, List.of(new Scenario.Turn("How many structures?", null)));
    Scenario gated = new Scenario("capability/stub", "Stub", List.of(), null, 3, List.of(new Scenario.Turn("How many structures?", null)));

    assertEquals(3, runner.tasks(reportOnly).size());
    assertEquals(1, runner.tasks(gated).size());

    List<RunRecord> runs = new ArrayList<>();

    for (var task : runner.tasks(reportOnly))
    {
      runs.addAll(task.call());
    }

    assertEquals(List.of(1, 2, 3), runs.stream().map(RunRecord::getRepetition).toList());
  }
}
