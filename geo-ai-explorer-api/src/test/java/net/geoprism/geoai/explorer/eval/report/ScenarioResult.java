package net.geoprism.geoai.explorer.eval.report;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import net.geoprism.geoai.explorer.eval.check.Scorer;
import net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.TurnRecord;
import net.geoprism.geoai.explorer.eval.run.ModelPricing;
import net.geoprism.geoai.explorer.eval.run.TokenUsage;
import net.geoprism.geoai.explorer.eval.scenario.Scenario;

/**
 * The outcome of all runs of one scenario: pass rate against its threshold,
 * where it tends to break, and why.
 *
 * @param turnPassRates
 *          pass rate of each turn across completed runs, in order
 * @param failureTypes
 *          failed turns grouped by {@link Scorer#failureType}
 * @param flakyTurns
 *          turns that passed only after a retry
 * @param worstTurn
 *          1-based index of the turn that failed most, or 0 when none failed
 */
public record ScenarioResult(String id, String category, String description, double threshold, Verdict verdict, int runs, int passed, int notRun, double passRate, List<Double> turnPassRates, Map<String, Integer> failureTypes, int flakyTurns, int worstTurn, long p50TurnMillis, long p95TurnMillis, long inputTokens, long outputTokens, long cacheReadTokens, long cacheWriteTokens, Double costUsd)
{
  public enum Verdict {
    PASS, FAIL, REPORT_ONLY, NOT_RUN
  }

  public static ScenarioResult of(Scenario scenario, List<RunRecord> records)
  {
    return of(scenario, records, null);
  }

  /**
   * @param pricing
   *          prices the runs' tokens; null leaves the cost out
   */
  public static ScenarioResult of(Scenario scenario, List<RunRecord> records, ModelPricing pricing)
  {
    return of(scenario.id(), scenario.category(), scenario.description(), scenario.threshold(), scenario.reportOnly(), scenario.turns().size(), records, pricing);
  }

  /**
   * For scenarios that are not chat conversations, such as the report section
   * writer's: the same result, from the scenario's id, category, description,
   * threshold and number of turns.
   *
   * @param pricing
   *          prices the runs' tokens; null leaves the cost out
   */
  public static ScenarioResult of(String id, String category, String description, double threshold, boolean reportOnly, int turnCount, List<RunRecord> records, ModelPricing pricing)
  {
    List<RunRecord> completed = records.stream().filter(r -> r.getStatus() != RunStatus.NOT_RUN).toList();

    int passed = (int) completed.stream().filter(r -> r.getStatus() == RunStatus.PASSED).count();
    double passRate = completed.isEmpty() ? 0 : (double) passed / completed.size();

    int[] turnPasses = new int[turnCount];
    int[] turnRuns = new int[turnCount];
    Map<String, Integer> failureTypes = new TreeMap<>();
    List<Long> latencies = new ArrayList<>();
    int flaky = 0;

    for (RunRecord run : completed)
    {
      for (TurnRecord turn : run.getTurns())
      {
        if (turn.isPinned())
        {
          continue;
        }

        int i = turn.getIndex() - 1;

        turnRuns[i]++;
        latencies.add(turn.getMillis());

        if (turn.isPassed())
        {
          turnPasses[i]++;
        }
        else
        {
          String type = Scorer.failureType(turn);

          failureTypes.merge(type == null ? "unknown" : type, 1, Integer::sum);
        }

        if (turn.isPassed() && turn.getChecks().stream().anyMatch(c -> c.getName().equals("first-attempt") && c.getStatus() == CheckStatus.WARN))
        {
          flaky++;
        }
      }
    }

    List<Double> turnPassRates = new ArrayList<>();
    int worstTurn = 0;
    int worstFailures = 0;

    for (int i = 0; i < turnCount; i++)
    {
      turnPassRates.add(turnRuns[i] == 0 ? null : (double) turnPasses[i] / turnRuns[i]);

      int failures = turnRuns[i] - turnPasses[i];

      if (failures > worstFailures)
      {
        worstFailures = failures;
        worstTurn = i + 1;
      }
    }

    Verdict verdict;

    if (completed.isEmpty())
    {
      verdict = Verdict.NOT_RUN;
    }
    else if (reportOnly)
    {
      verdict = Verdict.REPORT_ONLY;
    }
    else
    {
      verdict = passRate >= threshold ? Verdict.PASS : Verdict.FAIL;
    }

    latencies.sort(Long::compare);

    // Every run that started costs money, including one the budget cut short.
    TokenUsage usage = records.stream().map(RunRecord::usage).reduce(TokenUsage.NONE, TokenUsage::plus);

    return new ScenarioResult( //
        id, //
        category, //
        description, //
        threshold, //
        verdict, //
        completed.size(), //
        passed, //
        records.size() - completed.size(), //
        passRate, //
        turnPassRates, //
        failureTypes, //
        flaky, //
        worstTurn, //
        percentile(latencies, 0.5), //
        percentile(latencies, 0.95), //
        usage.input(), //
        usage.output(), //
        usage.cacheRead(), //
        usage.cacheWrite(), //
        pricing == null ? null : pricing.cost(usage));
  }

  static long percentile(List<Long> sorted, double p)
  {
    if (sorted.isEmpty())
    {
      return 0;
    }

    int index = (int) Math.ceil(p * sorted.size()) - 1;

    return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
  }
}
