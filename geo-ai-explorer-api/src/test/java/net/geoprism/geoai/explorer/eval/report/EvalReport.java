package net.geoprism.geoai.explorer.eval.report;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.run.TokenUsage;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes an evaluation's output folder:
 *
 * <pre>
 * target/llm-eval/&lt;timestamp&gt;-&lt;model&gt;/
 *   summary.md, summary.html   one row per scenario
 *   summary.json               the same, for comparing runs
 *   runs/&lt;scenario&gt;/&lt;n&gt;.json  the full transcript of each run
 * </pre>
 */
public class EvalReport
{
  public static final JsonMapper     JSON    = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();

  private final Path                 directory;

  private final String               modelId;

  private final String               mode;

  private final List<ScenarioResult> results = new ArrayList<>();

  public EvalReport(Path root, String modelId, String mode)
  {
    String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));

    this.directory = root.resolve(stamp + "-" + mode + "-" + modelId.replaceAll("[^A-Za-z0-9._-]", "_"));
    this.modelId = modelId;
    this.mode = mode;
  }

  public Path directory()
  {
    return directory;
  }

  public void writeRun(RunRecord run)
  {
    Path file = directory.resolve("runs").resolve(run.getScenarioId()).resolve(run.getRepetition() + ".json");

    try
    {
      Files.createDirectories(file.getParent());
      JSON.writeValue(file.toFile(), run);
    }
    catch (IOException e)
    {
      throw new UncheckedIOException(e);
    }
  }

  public synchronized void add(ScenarioResult result)
  {
    results.add(result);
  }

  /**
   * The estimated cost of every scenario, or null when any scenario wasn't
   * priced.
   */
  public synchronized Double costUsd()
  {
    if (results.isEmpty() || results.stream().anyMatch(r -> r.costUsd() == null))
    {
      return null;
    }

    return results.stream().mapToDouble(ScenarioResult::costUsd).sum();
  }

  public synchronized TokenUsage tokens()
  {
    return results.stream().map(r -> new TokenUsage(r.inputTokens(), r.outputTokens(), r.cacheReadTokens(), r.cacheWriteTokens())).reduce(TokenUsage.NONE, TokenUsage::plus);
  }

  public synchronized List<ScenarioResult> results()
  {
    return List.copyOf(results);
  }

  /**
   * Reads every run transcript under {@code <dir>/runs}.
   */
  public static List<RunRecord> readRuns(Path reportDirectory)
  {
    Path runs = reportDirectory.resolve("runs");

    if (!Files.isDirectory(runs))
    {
      throw new IllegalArgumentException("No runs folder in " + reportDirectory);
    }

    try (Stream<Path> files = Files.walk(runs))
    {
      return files.filter(p -> p.toString().endsWith(".json")).sorted().map(p -> JSON.readValue(p.toFile(), RunRecord.class)).toList();
    }
    catch (IOException e)
    {
      throw new UncheckedIOException(e);
    }
  }

  public synchronized void writeSummary()
  {
    try
    {
      Files.createDirectories(directory);

      Map<String, Object> summary = new LinkedHashMap<>();
      summary.put("model", modelId);
      summary.put("mode", mode);
      summary.put("estimatedCostUsd", costUsd());
      summary.put("tokens", tokens());
      summary.put("scenarios", results);

      JSON.writeValue(directory.resolve("summary.json").toFile(), summary);

      Files.writeString(directory.resolve("summary.md"), markdown(), StandardCharsets.UTF_8);
      Files.writeString(directory.resolve("summary.html"), html(), StandardCharsets.UTF_8);
    }
    catch (IOException e)
    {
      throw new UncheckedIOException(e);
    }
  }

  public synchronized String markdown()
  {
    StringBuilder md = new StringBuilder();

    md.append("# LLM evaluation: ").append(modelId).append("\n\n");
    md.append("Mode: ").append(mode).append(" · Scenarios: ").append(results.size());
    md.append(" · Failed: ").append(results.stream().filter(r -> r.verdict() == ScenarioResult.Verdict.FAIL).count());

    Double cost = costUsd();

    if (cost != null)
    {
      md.append(String.format(Locale.ROOT, " · Estimated cost: $%.2f", cost));
    }

    TokenUsage tokens = tokens();

    md.append(String.format(Locale.ROOT, "\n\nTokens: %,d input · %,d output · %,d cache read · %,d cache write", tokens.input(), tokens.output(), tokens.cacheRead(), tokens.cacheWrite()));

    md.append("\n\n");
    md.append("| Scenario | Result | Pass rate | Threshold | Runs | Flaky turns | Worst turn | Failure types | p50 / p95 turn | Cost |\n");
    md.append("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |\n");

    for (ScenarioResult r : results)
    {
      md.append("| ").append(r.id());
      md.append(" | ").append(r.verdict());
      md.append(" | ").append(percent(r.passRate()));
      md.append(" | ").append(r.threshold() <= 0 ? "report only" : percent(r.threshold()));
      md.append(" | ").append(r.runs()).append(r.notRun() > 0 ? " (+" + r.notRun() + " not run)" : "");
      md.append(" | ").append(r.flakyTurns());
      md.append(" | ").append(r.worstTurn() == 0 ? "-" : r.worstTurn() + " (" + percent(r.turnPassRates().get(r.worstTurn() - 1)) + ")");
      md.append(" | ").append(r.failureTypes().isEmpty() ? "-" : r.failureTypes().entrySet().stream().map(e -> e.getKey() + " ×" + e.getValue()).collect(Collectors.joining(", ")));
      md.append(" | ").append(seconds(r.p50TurnMillis())).append(" / ").append(seconds(r.p95TurnMillis()));
      md.append(" | ").append(r.costUsd() == null ? "-" : String.format(Locale.ROOT, "$%.3f", r.costUsd()));
      md.append(" |\n");
    }

    md.append("\nTranscripts: `runs/<scenario>/<n>.json`.\n");

    return md.toString();
  }

  private String html()
  {
    StringBuilder html = new StringBuilder();

    html.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>LLM evaluation: ").append(escape(modelId)).append("</title>");
    html.append("<style>body{font-family:system-ui,sans-serif;margin:2rem}table{border-collapse:collapse}td,th{border:1px solid #ccc;padding:4px 8px;text-align:left}");
    html.append(".PASS{color:#1a7f37}.FAIL{color:#cf222e;font-weight:600}.REPORT_ONLY,.NOT_RUN{color:#666}</style></head><body>");
    html.append("<h1>LLM evaluation: ").append(escape(modelId)).append("</h1>");
    html.append("<p>Mode: ").append(escape(mode)).append("</p>");
    html.append("<table><tr><th>Scenario</th><th>Result</th><th>Pass rate</th><th>Threshold</th><th>Runs</th><th>Turn pass rates</th><th>Failure types</th><th>Flaky turns</th><th>p50 / p95 turn</th></tr>");

    for (ScenarioResult r : results)
    {
      html.append("<tr><td>").append(escape(r.id())).append("</td>");
      html.append("<td class=\"").append(r.verdict()).append("\">").append(r.verdict()).append("</td>");
      html.append("<td>").append(percent(r.passRate())).append("</td>");
      html.append("<td>").append(r.threshold() <= 0 ? "report only" : percent(r.threshold())).append("</td>");
      html.append("<td>").append(r.runs()).append(r.notRun() > 0 ? " (+" + r.notRun() + " not run)" : "").append("</td>");
      html.append("<td>").append(r.turnPassRates().stream().map(EvalReport::percent).collect(Collectors.joining(" · "))).append("</td>");
      html.append("<td>").append(escape(r.failureTypes().toString())).append("</td>");
      html.append("<td>").append(r.flakyTurns()).append("</td>");
      html.append("<td>").append(seconds(r.p50TurnMillis())).append(" / ").append(seconds(r.p95TurnMillis())).append("</td></tr>");
    }

    html.append("</table></body></html>");

    return html.toString();
  }

  private static String percent(Double value)
  {
    return value == null ? "-" : Math.round(value * 100) + "%";
  }

  private static String seconds(long millis)
  {
    return String.format(Locale.ROOT, "%.1f s", millis / 1000.0);
  }

  private static String escape(String text)
  {
    return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
  }
}
