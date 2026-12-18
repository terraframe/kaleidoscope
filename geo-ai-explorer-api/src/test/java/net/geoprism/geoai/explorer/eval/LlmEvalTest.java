package net.geoprism.geoai.explorer.eval;

import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.condition.DisabledIfSystemProperty;
import org.opentest4j.TestAbortedException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import net.geoprism.geoai.explorer.core.config.AppProperties;
import net.geoprism.geoai.explorer.core.service.ChatService;
import net.geoprism.geoai.explorer.eval.check.Judge;
import net.geoprism.geoai.explorer.eval.check.ReferenceQueries;
import net.geoprism.geoai.explorer.eval.check.Scorer;
import net.geoprism.geoai.explorer.eval.data.FixtureDataset;
import net.geoprism.geoai.explorer.eval.record.TraceRecorder;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.report.EvalReport;
import net.geoprism.geoai.explorer.eval.report.ScenarioResult;
import net.geoprism.geoai.explorer.eval.run.Budget;
import net.geoprism.geoai.explorer.eval.run.ModelPricing;
import net.geoprism.geoai.explorer.eval.run.ScenarioRunner;
import net.geoprism.geoai.explorer.eval.scenario.Scenario;
import net.geoprism.geoai.explorer.eval.scenario.ScenarioLoader;

/**
 * The live LLM evaluation: every scenario, run against the real chat harness
 * and model ({@link EvalSettings#modelId()}), with the in-memory test graph.
 *
 * <p>
 * Excluded from {@code mvn test}. Run with:
 *
 * <pre>
 * mvn -pl geo-ai-explorer-api test -Pllm-eval -Deval.tier=smoke
 * mvn -pl geo-ai-explorer-api test -Pllm-eval
 * mvn -pl geo-ai-explorer-api test -Pllm-eval -Deval.scenarios=demo/*,repro/*
 * </pre>
 *
 * {@code smoke} runs the demo and capability scenarios once each; the
 * default, {@code full}, runs everything at its usual repetitions. Scenarios
 * run {@link EvalSettings#PARALLELISM} at a time ({@code -Deval.parallelism}).
 *
 * Each scenario is one JUnit test. It fails when its pass rate is below its
 * threshold; report-only scenarios never fail. The full report is written to
 * {@code target/llm-eval/}.
 */
@Tag("llm-eval")
@DisabledIfSystemProperty(named = "eval.replay", matches = ".+")
@DisabledIfSystemProperty(named = "eval.report.replay", matches = ".+")
@SpringBootTest(classes = EvalConfiguration.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
public class LlmEvalTest
{
  private static EvalReport report;

  private static Budget     budget;

  private static ExecutorService executor;

  @Autowired
  private ChatService       chat;

  @Autowired
  private TraceRecorder     recorder;

  @Autowired
  private AppProperties     properties;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry)
  {
    EvalConfiguration.registerProperties(registry);
  }

  @TestFactory
  Stream<DynamicTest> scenarios()
  {
    // Before anything else: a model without prices can't be costed, so it
    // doesn't run at all.
    ModelPricing pricing = ModelPricing.forModel(EvalSettings.modelId());
    ModelPricing.checkRegion(properties.getBedrockRegion().id());

    checkPreconditions();

    String filter = EvalSettings.scenarioFilter();
    List<Scenario> scenarios = ScenarioLoader.load(filter);

    if (scenarios.isEmpty())
    {
      throw new IllegalStateException("No scenarios match " + filter);
    }

    budget = new Budget(pricing);
    report = new EvalReport(Path.of(EvalSettings.OUTPUT_DIR), EvalSettings.modelId(), "live");

    Judge judge = EvalSettings.JUDGE_MODEL_ID.isBlank() ? null : new Judge.BedrockJudge(EvalSettings.JUDGE_MODEL_ID, properties.getBedrockRegion(), properties.getCredentialsProvider());
    Scorer scorer = new Scorer(new ReferenceQueries(FixtureDataset::get), judge);
    ScenarioRunner runner = new ScenarioRunner(chat, recorder, scorer, budget, EvalSettings.modelId());

    /*
     * Start every scenario now, PARALLELISM at a time. Each test waits for its
     * own scenario, so results appear as scenarios finish, in file order.
     */
    executor = Executors.newFixedThreadPool(Math.min(EvalSettings.parallelism(), scenarios.size()));

    Map<String, List<Future<List<RunRecord>>>> pending = new LinkedHashMap<>();

    for (Scenario scenario : scenarios)
    {
      pending.put(scenario.id(), runner.tasks(scenario).stream().map(executor::submit).toList());
    }

    return scenarios.stream().map(scenario -> DynamicTest.dynamicTest(scenario.id(), () -> {
      List<RunRecord> runs = new ArrayList<>();

      for (Future<List<RunRecord>> task : pending.get(scenario.id()))
      {
        try
        {
          runs.addAll(task.get());
        }
        catch (ExecutionException e)
        {
          throw e.getCause();
        }
      }

      runs.stream().filter(run -> run.getStartedAt() != null).forEach(report::writeRun);

      ScenarioResult result = ScenarioResult.of(scenario, runs, pricing);
      report.add(result);

      if (result.verdict() == ScenarioResult.Verdict.NOT_RUN)
      {
        throw new TestAbortedException(scenario.id() + " was not run: " + runs.get(0).getNotRunReason());
      }

      assertNotEquals(ScenarioResult.Verdict.FAIL, result.verdict(), () -> String.format("%s passed %d of %d runs (%.0f%%), below its %.0f%% threshold. Failure types: %s. See %s", scenario.id(), result.passed(), result.runs(), result.passRate() * 100, result.threshold() * 100, result.failureTypes(), report.directory().resolve("runs").resolve(scenario.id())));
    }));
  }

  @AfterAll
  static void writeReport()
  {
    if (executor != null)
    {
      executor.shutdownNow();
    }

    if (report != null)
    {
      report.writeSummary();

      System.out.println();
      System.out.println(report.markdown());
      System.out.println("Report: " + report.directory().toAbsolutePath().resolve("summary.html"));
    }
  }

  private void checkPreconditions()
  {
    if (properties.getChatAgentHarnessArn() == null || properties.getChatAgentHarnessArn().isBlank())
    {
      throw new IllegalStateException("bedrock.chat.agent.harnessArn is not set. Put it in geo-ai-explorer-api/" + EvalSettings.CONFIG_FILE + " (see src/test/resources/llm-eval/README.md), pass -Deval.config=<file>, or set BEDROCK_CHAT_AGENT_HARNESSARN.");
    }

    if (!FixtureDataset.isAvailable())
    {
      throw new IllegalStateException("The SPN test data is missing: expected classpath:" + EvalSettings.DATASET_RESOURCE + " or -Deval.dataset=<file>. See src/test/resources/llm-eval/README.md.");
    }

    // Load now so a bad export fails before any model call.
    FixtureDataset.get();
  }
}
