package net.geoprism.geoai.explorer.eval;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import net.geoprism.geoai.explorer.eval.check.Judge;
import net.geoprism.geoai.explorer.eval.check.ReferenceQueries;
import net.geoprism.geoai.explorer.eval.check.Scorer;
import net.geoprism.geoai.explorer.eval.data.FixtureDataset;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunStatus;
import net.geoprism.geoai.explorer.eval.report.EvalReport;
import net.geoprism.geoai.explorer.eval.report.ScenarioResult;
import net.geoprism.geoai.explorer.eval.run.ModelPricing;
import net.geoprism.geoai.explorer.eval.scenario.Scenario;
import net.geoprism.geoai.explorer.eval.scenario.ScenarioLoader;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.providers.DefaultAwsRegionProviderChain;

/**
 * Re-scores a saved live run with the current checks and scenario files,
 * without calling the chat model. Use it after changing a check, a reference
 * query or a scenario's expectations:
 *
 * <pre>
 * mvn -pl geo-ai-explorer-api test -Pllm-eval -Deval.replay=target/llm-eval/&lt;run folder&gt;
 * </pre>
 *
 * The new report is written to its own folder; the original is unchanged.
 * Judge checks call the judge model when {@link EvalSettings#JUDGE_MODEL_ID}
 * is set.
 */
@Tag("llm-eval")
@EnabledIfSystemProperty(named = "eval.replay", matches = ".+")
public class LlmEvalReplayTest
{
  @Test
  public void replay()
  {
    Path source = Path.of(System.getProperty("eval.replay"));

    List<RunRecord> runs = EvalReport.readRuns(source);

    Map<String, Scenario> scenarios = ScenarioLoader.loadAll().stream().collect(Collectors.toMap(Scenario::id, Function.identity()));

    ReferenceQueries references = FixtureDataset.isAvailable() ? new ReferenceQueries(FixtureDataset::get) : null;

    Judge judge = EvalSettings.JUDGE_MODEL_ID.isBlank() ? null : new Judge.BedrockJudge(EvalSettings.JUDGE_MODEL_ID, DefaultAwsRegionProviderChain.builder().build().getRegion(), DefaultCredentialsProvider.create());

    Scorer scorer = new Scorer(references, judge);

    String model = runs.isEmpty() ? "unknown" : runs.get(0).getModelId();

    EvalReport report = new EvalReport(Path.of(EvalSettings.OUTPUT_DIR), model, "replay");

    Map<String, List<RunRecord>> byScenario = new LinkedHashMap<>();

    for (RunRecord run : runs)
    {
      byScenario.computeIfAbsent(run.getScenarioId(), key -> new ArrayList<>()).add(run);
    }

    byScenario.forEach((id, scenarioRuns) -> {
      Scenario scenario = scenarios.get(id);

      if (scenario == null)
      {
        System.out.println("Skipping " + id + ": its scenario file no longer exists");
        return;
      }

      List<RunRecord> rescored = new ArrayList<>();

      for (RunRecord run : scenarioRuns)
      {
        if (run.getStatus() != RunStatus.NOT_RUN)
        {
          if (run.getTurns().size() > scenario.turns().size())
          {
            System.out.println("Skipping " + id + " #" + run.getRepetition() + ": the scenario now has fewer turns than the recording");
            continue;
          }

          scorer.score(scenario, run);
        }

        report.writeRun(run);
        rescored.add(run);
      }

      report.add(ScenarioResult.of(scenario, rescored, ModelPricing.forModel(model)));
    });

    report.writeSummary();

    System.out.println();
    System.out.println(report.markdown());
    System.out.println("Report: " + report.directory().toAbsolutePath().resolve("summary.html"));
  }
}
