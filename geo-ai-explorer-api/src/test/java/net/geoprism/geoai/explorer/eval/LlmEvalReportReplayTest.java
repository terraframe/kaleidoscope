/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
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

import net.geoprism.geoai.explorer.core.service.ReportTemplateService;
import net.geoprism.geoai.explorer.eval.check.Judge;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunStatus;
import net.geoprism.geoai.explorer.eval.report.EvalReport;
import net.geoprism.geoai.explorer.eval.report.ScenarioResult;
import net.geoprism.geoai.explorer.eval.run.ModelPricing;
import net.geoprism.geoai.explorer.eval.section.FactFixtures;
import net.geoprism.geoai.explorer.eval.section.FactFixtures.Fixture;
import net.geoprism.geoai.explorer.eval.section.SectionContext;
import net.geoprism.geoai.explorer.eval.section.SectionScenario;
import net.geoprism.geoai.explorer.eval.section.SectionScenarioLoader;
import net.geoprism.geoai.explorer.eval.section.SectionScorer;
import software.amazon.awssdk.auth.credentials.DefaultCredentialsProvider;
import software.amazon.awssdk.regions.providers.DefaultAwsRegionProviderChain;

/**
 * Re-scores a saved section writer run with the current checks, scenario
 * files, fact fixtures and templates, without calling the model. Use it after
 * changing a check or a scenario's expectations:
 *
 * <pre>
 * mvn -pl geo-ai-explorer-api test -Pllm-eval -Dtest=LlmEvalReportReplayTest -Deval.report.replay=target/llm-eval/&lt;run folder&gt;
 * </pre>
 *
 * The new report is written to its own folder; the original is unchanged.
 * Changing a fact's figures can turn grounded figures ungrounded, so re-run
 * the live evaluation after changing a fixture.
 */
@Tag("llm-eval")
@EnabledIfSystemProperty(named = "eval.report.replay", matches = ".+")
public class LlmEvalReportReplayTest
{
  @Test
  public void replay()
  {
    Path source = Path.of(System.getProperty("eval.report.replay"));

    List<RunRecord> runs = EvalReport.readRuns(source);

    Map<String, SectionScenario> scenarios = SectionScenarioLoader.loadAll().stream().collect(Collectors.toMap(SectionScenario::id, Function.identity()));
    Map<String, Fixture> fixtures = FactFixtures.loadAll();
    ReportTemplateService templates = new ReportTemplateService();

    Judge judge = EvalSettings.JUDGE_MODEL_ID.isBlank() ? null : new Judge.BedrockJudge(EvalSettings.JUDGE_MODEL_ID, DefaultAwsRegionProviderChain.builder().build().getRegion(), DefaultCredentialsProvider.create());

    SectionScorer scorer = new SectionScorer(judge);

    String model = runs.isEmpty() ? "unknown" : runs.get(0).getModelId();

    EvalReport report = new EvalReport(Path.of(EvalSettings.OUTPUT_DIR), model, "replay-report");

    Map<String, List<RunRecord>> byScenario = new LinkedHashMap<>();

    for (RunRecord run : runs)
    {
      byScenario.computeIfAbsent(run.getScenarioId(), key -> new ArrayList<>()).add(run);
    }

    byScenario.forEach((id, scenarioRuns) -> {
      SectionScenario scenario = scenarios.get(id);

      if (scenario == null)
      {
        System.out.println("Skipping " + id + ": its section scenario file no longer exists");
        return;
      }

      SectionContext context = SectionContext.of(scenario, templates, fixtures.get(scenario.facts()));

      for (RunRecord run : scenarioRuns)
      {
        if (run.getStatus() != RunStatus.NOT_RUN)
        {
          scorer.score(scenario, context, run);
        }

        report.writeRun(run);
      }

      report.add(ScenarioResult.of(scenario.id(), scenario.category(), scenario.description(), scenario.threshold(), scenario.reportOnly(), 1, scenarioRuns, ModelPricing.forModel(model)));
    });

    report.writeSummary();

    System.out.println();
    System.out.println(report.markdown());
    System.out.println("Report: " + report.directory().toAbsolutePath().resolve("summary.html"));
  }
}
