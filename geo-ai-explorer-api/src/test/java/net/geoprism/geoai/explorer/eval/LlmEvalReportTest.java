/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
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
import net.geoprism.geoai.explorer.core.service.FactService;
import net.geoprism.geoai.explorer.core.service.ProjectService;
import net.geoprism.geoai.explorer.core.service.ReportService;
import net.geoprism.geoai.explorer.core.service.ReportTemplateService;
import net.geoprism.geoai.explorer.eval.check.Judge;
import net.geoprism.geoai.explorer.eval.record.TraceRecorder;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.report.EvalReport;
import net.geoprism.geoai.explorer.eval.report.ScenarioResult;
import net.geoprism.geoai.explorer.eval.run.Budget;
import net.geoprism.geoai.explorer.eval.run.ModelPricing;
import net.geoprism.geoai.explorer.eval.section.FactFixtures;
import net.geoprism.geoai.explorer.eval.section.FactFixtures.Fixture;
import net.geoprism.geoai.explorer.eval.section.FactFixtures.Seeded;
import net.geoprism.geoai.explorer.eval.section.SectionContext;
import net.geoprism.geoai.explorer.eval.section.SectionRunner;
import net.geoprism.geoai.explorer.eval.section.SectionScenario;
import net.geoprism.geoai.explorer.eval.section.SectionScenarioLoader;
import net.geoprism.geoai.explorer.eval.section.SectionScorer;
import net.geoprism.geoai.explorer.eval.section.SectionSettings;

/**
 * The live evaluation of the report section writer: every section scenario,
 * run through {@link ReportService#generateSection} against the real harness
 * and model ({@link EvalSettings#modelId()}), with the fact fixtures saved in
 * the in-memory database the writer's tools read.
 *
 * <p>
 * Excluded from {@code mvn test}. Run with:
 *
 * <pre>
 * mvn -pl geo-ai-explorer-api test -Pllm-eval -Dtest=LlmEvalReportTest -Deval.tier=smoke
 * mvn -pl geo-ai-explorer-api test -Pllm-eval -Dtest=LlmEvalReportTest
 * mvn -pl geo-ai-explorer-api test -Pllm-eval -Dtest=LlmEvalReportTest -Deval.report.scenarios=capability/ned-*
 * </pre>
 *
 * Without {@code -Dtest}, {@code -Pllm-eval} runs this and the chat
 * evaluation ({@link LlmEvalTest}). Scenarios, tiers, thresholds, the model
 * and the cost limit work as there; see
 * {@code src/test/resources/llm-eval/report/README.md}.
 *
 * Each scenario is one JUnit test. It fails when its pass rate is below its
 * threshold; report-only scenarios never fail. The report is written to
 * {@code target/llm-eval/<timestamp>-live-report-<model>/}.
 */
@Tag("llm-eval")
@DisabledIfSystemProperty(named = "eval.report.replay", matches = ".+")
@DisabledIfSystemProperty(named = "eval.replay", matches = ".+")
@SpringBootTest(classes = EvalConfiguration.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
public class LlmEvalReportTest
{
  private static EvalReport      report;

  private static ExecutorService executor;

  @Autowired
  private ReportService          reports;

  @Autowired
  private ReportTemplateService  templates;

  @Autowired
  private ProjectService         projects;

  @Autowired
  private FactService            facts;

  @Autowired
  private TraceRecorder          recorder;

  @Autowired
  private AppProperties          properties;

  @DynamicPropertySource
  static void properties(DynamicPropertyRegistry registry)
  {
    EvalConfiguration.registerProperties(registry);
  }

  @TestFactory
  Stream<DynamicTest> sections()
  {
    // Before anything else: a model without prices can't be costed, so it
    // doesn't run at all.
    ModelPricing pricing = ModelPricing.forModel(EvalSettings.modelId());
    ModelPricing.checkRegion(properties.getBedrockRegion().id());

    if (properties.getChatAgentHarnessArn() == null || properties.getChatAgentHarnessArn().isBlank())
    {
      throw new IllegalStateException("bedrock.chat.agent.harnessArn is not set. Put it in geo-ai-explorer-api/" + EvalSettings.CONFIG_FILE + " (see src/test/resources/llm-eval/README.md), pass -Deval.config=<file>, or set BEDROCK_CHAT_AGENT_HARNESSARN.");
    }

    String filter = SectionSettings.scenarioFilter();
    List<SectionScenario> scenarios = SectionScenarioLoader.load(filter);

    if (scenarios.isEmpty())
    {
      throw new IllegalStateException("No section scenarios match " + filter);
    }

    // Everything a scenario refers to resolves before any model call
    Map<String, Fixture> fixtures = FactFixtures.loadAll();
    Map<String, SectionContext> contexts = new LinkedHashMap<>();

    for (SectionScenario scenario : scenarios)
    {
      contexts.put(scenario.id(), SectionContext.of(scenario, templates, fixtures.get(scenario.facts())));
    }

    Map<String, Seeded> seeded = FactFixtures.seed(fixtures, projects, facts);

    Budget budget = new Budget(pricing);
    report = new EvalReport(Path.of(EvalSettings.OUTPUT_DIR), EvalSettings.modelId(), "live-report");

    Judge judge = EvalSettings.JUDGE_MODEL_ID.isBlank() ? null : new Judge.BedrockJudge(EvalSettings.JUDGE_MODEL_ID, properties.getBedrockRegion(), properties.getCredentialsProvider());
    SectionRunner runner = new SectionRunner(reports, recorder, new SectionScorer(judge), budget, EvalSettings.modelId());

    /*
     * Start every scenario now, PARALLELISM at a time. Each test waits for its
     * own scenario, so results appear as scenarios finish, in file order.
     */
    executor = Executors.newFixedThreadPool(Math.min(EvalSettings.parallelism(), scenarios.size()));

    Map<String, List<Future<List<RunRecord>>>> pending = new LinkedHashMap<>();

    for (SectionScenario scenario : scenarios)
    {
      SectionContext context = contexts.get(scenario.id());

      pending.put(scenario.id(), runner.tasks(scenario, context, seeded.get(scenario.facts())).stream().map(executor::submit).toList());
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

      ScenarioResult result = ScenarioResult.of(scenario.id(), scenario.category(), scenario.description(), scenario.threshold(), scenario.reportOnly(), 1, runs, pricing);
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
}
