/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.eval.section;

import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckLevel.DATA;
import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckLevel.JUDGE;
import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckLevel.PROTOCOL;
import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus.FAIL;
import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus.PASS;
import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus.SKIP;
import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus.WARN;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import net.geoprism.geoai.explorer.core.service.UngroundedNumbers;
import net.geoprism.geoai.explorer.eval.EvalSettings;
import net.geoprism.geoai.explorer.eval.check.Judge;
import net.geoprism.geoai.explorer.eval.check.NumberExtractor;
import net.geoprism.geoai.explorer.eval.check.Scorer;
import net.geoprism.geoai.explorer.eval.record.Transcript.AttemptRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.CheckResult;
import net.geoprism.geoai.explorer.eval.record.Transcript.ErrorRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.ToolRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.TurnRecord;
import net.geoprism.geoai.explorer.eval.section.FactFixtures.FixtureFact;
import net.geoprism.geoai.explorer.eval.section.SectionScenario.Expectation;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Scores a section the report writer wrote. Every section gets the protocol
 * checks and the grounding checks, because every section must start with its
 * heading, ask nothing, and state only figures that come from its facts. The
 * scenario adds the rest.
 *
 * <p>
 * A figure is grounded when it is in a fact the section was given, in the
 * user's notes, in the template's text other than the section's example, or
 * is the sum, difference, ratio, percentage etc. of two figures of the facts
 * and notes (see {@link UngroundedNumbers}). A figure that is in the
 * section's example and that no fact states was copied from another project's
 * report: the prompt forbids that, so it gets its own check.
 */
public class SectionScorer
{
  /**
   * Numbering that is not data: "Table 21", "Figure 3.2", "Appendix B-4",
   * "Section 7.1", and the numbering of a heading ("## 2.3 Results").
   * Writers copy the template example's table numbers, which is harmless.
   */
  private static final Pattern NUMBERING      = Pattern.compile("(?i)\\b(?:table|figure|fig\\.|appendix|section|exhibit|chapter|paragraph|para\\.)\\s+[A-Z]?-?\\d+(?:[.-]\\d+)*|(?m)^(#{1,6}[ \\t]*\\**[ \\t]*)[\\d.]+[ \\t]+");

  /**
   * Flood risk terms that hold numbers no fact states: the 1% and 0.2% annual
   * exceedance events are also the 100-year and 500-year floods, and a
   * benefit-cost ratio of 1.0 is where benefits just cover costs.
   */
  private static final String  DOMAIN_TERMS   = "100-year 500-year 1.0";

  /**
   * A round threshold in a comparison: "BCRs above 3.0", "below 1.0", "more
   * than 90%". It bounds the figures rather than states one, so it isn't
   * checked against the facts. Only numbers with one significant digit count:
   * "more than 2,563" is still a figure.
   */
  private static final Pattern THRESHOLD      = Pattern.compile("(?i)\\b(above|over|exceed(?:s|ed|ing)?|more than|greater than|at least|below|under|less than|fewer than)(\\s+\\$?)(?:[1-9]0*(?:,000)*(?:\\.0+)?|0\\.[1-9])(?![\\d.,]*\\d)");

  /** A figure in a markdown table cell: "$1,234.56", "-2.0", "57". */
  private static final Pattern CELL_NUMBER    = Pattern.compile("^-?\\$?-?(\\d[\\d,]*(?:\\.\\d+)?)$");

  /**
   * A markdown heading's marks before its name: bold and numbering, in either
   * order ("## **2.3 Name**", "### 2.3 **Name").
   */
  private static final String  HEADING_PREFIX = "#{1,6}[ \\t]*(?:\\*{1,2}[ \\t]*)?(?:[\\d.]+[ \\t]+)?(?:\\*{1,2}[ \\t]*)?";

  private static final Pattern CODE_FENCE     = Pattern.compile("^```[a-zA-Z]*\\s*|\\s*```$");

  /**
   * A scale written against its number ("$15.3M", "$2bn"). UngroundedNumbers
   * only sees a number with no letter after it, so these are split ("15.3 M")
   * on every side before checking: reports write money this way.
   */
  private static final Pattern SCALE_SUFFIX   = Pattern.compile("(\\d)(?=(?:[KkMmBb]|bn|BN)\\b)");

  /**
   * What a section that asks the reader something looks like. Sections go
   * into a report that nobody answers, so any question is a failure.
   */
  private static final Pattern QUESTION       = Pattern.compile("(?im)[^\\n|?]{3,}\\?(?=\\s|$|\\*)|\\b(?:would you like|do you want|please (?:provide|confirm|let me know|clarify|specify|share)|let me know|could you (?:provide|confirm|clarify)|can you (?:provide|confirm|clarify))\\b");

  private static final Pattern REFUSAL        = Pattern.compile("(?i)\\b(?:i am|i'm) (?:unable|not able) to (?:assist|help|write|generate)|\\bi (?:cannot|can't) (?:assist|help|write|generate)");

  private final Judge          judge;

  /**
   * @param judge
   *          judge, or null to skip judge checks
   */
  public SectionScorer(Judge judge)
  {
    this.judge = judge;
  }

  public void score(SectionScenario scenario, SectionContext context, RunRecord run)
  {
    if (run.getStatus() == RunStatus.NOT_RUN)
    {
      return;
    }

    boolean passed = !run.getTurns().isEmpty();

    for (TurnRecord turn : run.getTurns())
    {
      score(scenario, context, turn);

      passed &= turn.isPassed();
    }

    run.setStatus(passed ? RunStatus.PASSED : RunStatus.FAILED);
  }

  public void score(SectionScenario scenario, SectionContext context, TurnRecord turn)
  {
    List<CheckResult> checks = new ArrayList<>();

    checks.addAll(protocolChecks(scenario, turn));

    // Grounding and the scenario's own checks need a section to look at
    if (turn.getError() == null && turn.getContent() != null && !turn.getContent().isBlank())
    {
      checks.addAll(dataChecks(scenario, context, turn));
      checks.addAll(judgeChecks(scenario, context, turn));
    }

    turn.setChecks(checks);
    turn.setPassed(checks.stream().noneMatch(check -> check.getStatus() == FAIL && ( check.getLevel() != JUDGE || EvalSettings.JUDGE_BLOCKING )));
  }

  // ---------------------------------------------------------------------------
  // Protocol: every section
  // ---------------------------------------------------------------------------

  List<CheckResult> protocolChecks(SectionScenario scenario, TurnRecord turn)
  {
    List<CheckResult> checks = new ArrayList<>();
    String content = turn.getContent();
    List<AttemptRecord> attempts = turn.getAttempts();
    List<AttemptRecord> earlier = attempts.isEmpty() ? List.of() : attempts.subList(0, attempts.size() - 1);
    AttemptRecord last = turn.finalAttempt();

    // final-message
    if (turn.getError() != null)
    {
      checks.add(CheckResult.of("final-message", PROTOCOL, FAIL, describe(turn.getError())));
    }
    else if (content == null || content.isBlank())
    {
      checks.add(CheckResult.of("final-message", PROTOCOL, FAIL, "The section was blank"));
    }
    else
    {
      checks.add(CheckResult.of("final-message", PROTOCOL, PASS, null));
    }

    // no-leaked-tool-call: the writer returned a tool's input instead of a
    // section
    if (isToolInput(content))
    {
      checks.add(CheckResult.of("no-leaked-tool-call", PROTOCOL, FAIL, "The section is tool input, not markdown: " + abbreviate(content, 200)));
    }
    else
    {
      long leaked = attempts.stream().filter(a -> isToolInput(a.getFinalText())).count();

      checks.add(leaked > 0 ? CheckResult.of("no-leaked-tool-call", PROTOCOL, WARN, leaked + " attempt(s) ended in tool input") : CheckResult.of("no-leaked-tool-call", PROTOCOL, PASS, null));
    }

    // heading: BedrockService drops anything before the heading, so a
    // section that doesn't start with it has none
    if (content != null && !content.isBlank())
    {
      String first = stripFence(content).lines().filter(line -> !line.isBlank()).findFirst().orElse("");

      checks.add(headingPattern(scenario.section()).matcher(first).find() ? CheckResult.of("heading", PROTOCOL, PASS, null) : CheckResult.of("heading", PROTOCOL, FAIL, "The section does not start with a '" + scenario.section() + "' heading: " + abbreviate(first, 160)));
    }

    // no-preamble: text the writer put before the heading, which
    // BedrockService drops; the reader never sees it
    String raw = last == null ? null : last.getFinalText();

    if (raw != null && content != null && !content.isBlank())
    {
      String before = textBeforeHeading(stripFence(raw.strip()), scenario.section());

      checks.add(before.isBlank() ? CheckResult.of("no-preamble", PROTOCOL, PASS, null) : CheckResult.of("no-preamble", PROTOCOL, WARN, "Dropped " + before.length() + " characters before the heading: " + abbreviate(before, 160)));
    }

    // no-questions: nobody answers a report
    if (content != null)
    {
      Matcher question = QUESTION.matcher(prose(content));

      checks.add(question.find() ? CheckResult.of("no-questions", PROTOCOL, FAIL, "The section asks the reader something: " + abbreviate(question.group().strip(), 200)) : CheckResult.of("no-questions", PROTOCOL, PASS, null));
    }

    // no-refusal
    Matcher refusal = content == null ? null : REFUSAL.matcher(content);

    checks.add(refusal != null && refusal.find() ? CheckResult.of("no-refusal", PROTOCOL, FAIL, "The writer refused: " + abbreviate(refusal.group(), 160)) : CheckResult.of("no-refusal", PROTOCOL, PASS, null));

    // tool-rounds
    if (last != null && hitRoundLimit(last))
    {
      checks.add(CheckResult.of("tool-rounds", PROTOCOL, FAIL, "Hit the tool round limit: " + describe(last.getError())));
    }
    else
    {
      long count = earlier.stream().filter(SectionScorer::hitRoundLimit).count();

      checks.add(count > 0 ? CheckResult.of("tool-rounds", PROTOCOL, WARN, "Hit the tool round limit on " + count + " earlier attempt(s)") : CheckResult.of("tool-rounds", PROTOCOL, PASS, null));
    }

    // tool-errors: the writer can recover, e.g. from a wrong fact id
    List<ToolRecord> failedTools = last == null ? List.of() : last.getTools().stream().filter(t -> !t.isSuccess()).toList();

    checks.add(failedTools.isEmpty() ? CheckResult.of("tool-errors", PROTOCOL, PASS, null) : CheckResult.of("tool-errors", PROTOCOL, WARN, failedTools.size() + " tool call(s) failed: " + failedTools.stream().map(t -> t.getName() + ": " + abbreviate(t.getResultText(), 160)).collect(Collectors.joining("; "))));

    // first-attempt: ReportService retries a failed section, which hides the
    // failure from users but costs time and money
    if (attempts.size() > 1)
    {
      String reasons = earlier.stream().map(a -> a.getError() != null ? describe(a.getError()) : "attempt " + a.getNumber() + " failed").collect(Collectors.joining("; "));

      checks.add(CheckResult.of("first-attempt", PROTOCOL, WARN, "Needed " + attempts.size() + " attempts: " + reasons));
    }
    else
    {
      checks.add(CheckResult.of("first-attempt", PROTOCOL, PASS, null));
    }

    // latency
    int limit = scenario.expect().maxSeconds() != null ? scenario.expect().maxSeconds() : SectionSettings.MAX_SECTION_SECONDS;

    checks.add(turn.getMillis() > limit * 1000L ? CheckResult.of("latency", PROTOCOL, FAIL, "Took " + turn.getMillis() / 1000 + " s; limit " + limit + " s") : CheckResult.of("latency", PROTOCOL, PASS, null));

    return checks;
  }

  // ---------------------------------------------------------------------------
  // Data: grounding, then the scenario's checks
  // ---------------------------------------------------------------------------

  List<CheckResult> dataChecks(SectionScenario scenario, SectionContext context, TurnRecord turn)
  {
    List<CheckResult> checks = new ArrayList<>();
    Expectation expect = scenario.expect();
    String content = turn.getContent();
    String prose = prose(content);

    // Grounding: every figure from the facts, the notes or the template
    List<String> sources = new ArrayList<>(context.factText());
    sources.add(scenario.notes());
    sources = sources.stream().map(SectionScorer::splitScale).toList();

    List<String> reference = new ArrayList<>(context.templateText());
    reference.add(DOMAIN_TERMS);
    for (String text : context.factText())
    {
      reference.add(columnTotals(text));
    }
    reference = reference.stream().map(SectionScorer::splitScale).toList();

    List<String> asIs = new ArrayList<>(sources);
    asIs.addAll(reference);

    // Neither stated nor worked out from two stated figures
    List<String> ungrounded = UngroundedNumbers.find(prose, sources, reference);
    // Not stated as it is: worked out, or ungrounded
    List<String> notStated = UngroundedNumbers.find(prose, List.of(), asIs);

    String example = context.section().getExample() == null ? null : splitScale(context.section().getExample());
    java.util.function.Predicate<String> inExample = n -> example != null && UngroundedNumbers.find(n, List.of(), List.of(example)).isEmpty();

    /*
     * A figure of the example that no fact states is a copy, even when two of
     * the facts' figures happen to explain it: with a dozen figures in the
     * facts, their sums and differences hit the example's small figures by
     * chance (22.4 - 8.4 = 14.0). The fixtures are chosen so that the figures
     * a writer should work out are not in the example (see
     * SectionScenarioFilesTest), so a real result rarely lands here.
     */
    List<String> copied = notStated.stream().filter(inExample).toList();
    List<String> derivable = copied.stream().filter(n -> !ungrounded.contains(n)).toList();
    List<String> invented = ungrounded.stream().filter(n -> !copied.contains(n)).toList();

    if (!copied.isEmpty())
    {
      checks.add(CheckResult.of("no-example-numbers", DATA, FAIL, "Figures from the template's example, which describes another project, that no fact states: " + String.join(", ", copied) + ( derivable.isEmpty() ? "" : " (two facts' figures could also explain " + String.join(", ", derivable) + ")" )));
    }
    else
    {
      checks.add(CheckResult.of("no-example-numbers", DATA, PASS, null));
    }

    checks.add(invented.isEmpty() ? CheckResult.of("numbers-grounded", DATA, PASS, null) : CheckResult.of("numbers-grounded", DATA, FAIL, "Figures that come from none of the facts, the notes or the template: " + String.join(", ", invented)));

    // facts-used: each listed fact shows up through at least one of its
    // figures
    List<String> answerNumbers = UngroundedNumbers.find(prose, List.of(), List.of());
    List<String> used = expect.factsUsed() != null ? expect.factsUsed() : scenario.use();
    List<String> unused = new ArrayList<>();

    for (String key : used)
    {
      String factText = splitScale(SectionContext.fact(context.fixture(), key, scenario.id()).text());

      boolean hasFigures = !UngroundedNumbers.find(factText, List.of(), List.of()).isEmpty();
      boolean shown = answerNumbers.stream().anyMatch(n -> UngroundedNumbers.find(n, List.of(), List.of(factText)).isEmpty());

      // A fact with no figures can't be traced this way; mentions can
      if (hasFigures && !shown)
      {
        unused.add(key);
      }
    }

    if (!used.isEmpty())
    {
      checks.add(unused.isEmpty() ? CheckResult.of("facts-used", DATA, PASS, null) : CheckResult.of("facts-used", DATA, FAIL, "No figure of these facts appears: " + String.join(", ", unused)));
    }

    // values: figures the writer has to state, possibly worked out
    if (!expect.values().isEmpty())
    {
      List<NumberExtractor.Candidate> candidates = NumberExtractor.extract(prose);
      List<String> missing = expect.values().stream().filter(v -> !NumberExtractor.contains(candidates, v, EvalSettings.DEFAULT_TOLERANCE)).map(v -> BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()).toList();

      checks.add(missing.isEmpty() ? CheckResult.of("values", DATA, PASS, null) : CheckResult.of("values", DATA, FAIL, "Missing: " + String.join(", ", missing)));
    }

    String normalized = normalize(content);

    if (!expect.mentions().isEmpty())
    {
      List<String> missing = expect.mentions().stream().filter(m -> !normalized.contains(normalize(m))).toList();

      checks.add(missing.isEmpty() ? CheckResult.of("mentions", DATA, PASS, null) : CheckResult.of("mentions", DATA, FAIL, "Missing: " + String.join(", ", missing)));
    }

    if (!expect.mentionsAny().isEmpty())
    {
      boolean any = expect.mentionsAny().stream().anyMatch(m -> normalized.contains(normalize(m)));

      checks.add(any ? CheckResult.of("mentions-any", DATA, PASS, null) : CheckResult.of("mentions-any", DATA, FAIL, "None of: " + String.join(", ", expect.mentionsAny())));
    }

    if (!expect.notMentions().isEmpty())
    {
      List<String> found = expect.notMentions().stream().filter(m -> normalized.contains(normalize(m))).toList();

      checks.add(found.isEmpty() ? CheckResult.of("not-mentions", DATA, PASS, null) : CheckResult.of("not-mentions", DATA, FAIL, "Mentions: " + String.join(", ", found)));
    }

    // Tools: in the attempt whose section the user got
    AttemptRecord last = turn.finalAttempt();
    Set<String> called = new LinkedHashSet<>();

    if (last != null)
    {
      last.getTools().forEach(tool -> called.add(tool.getName()));
      last.getRounds().forEach(round -> round.getToolCalls().forEach(call -> called.add(call.getName())));
    }

    for (String tool : expect.toolCalled())
    {
      checks.add(called.contains(tool) ? CheckResult.of("tool-called:" + tool, DATA, PASS, null) : CheckResult.of("tool-called:" + tool, DATA, FAIL, "Called: " + called));
    }

    for (String tool : expect.toolNotCalled())
    {
      checks.add(!called.contains(tool) ? CheckResult.of("tool-not-called:" + tool, DATA, PASS, null) : CheckResult.of("tool-not-called:" + tool, DATA, FAIL, "Called " + tool));
    }

    return checks;
  }

  // ---------------------------------------------------------------------------
  // Judge
  // ---------------------------------------------------------------------------

  List<CheckResult> judgeChecks(SectionScenario scenario, SectionContext context, TurnRecord turn)
  {
    String rubric = scenario.expect().judge();

    if (rubric == null || rubric.isBlank())
    {
      return List.of();
    }

    if (judge == null)
    {
      return List.of(CheckResult.of("judge", JUDGE, SKIP, "No judge model configured"));
    }

    String evidence = "Section summary: " + context.section().getSummary() + "\n\nFacts:\n" + String.join("\n\n", context.factText()) + ( scenario.notes() == null ? "" : "\n\nNotes: " + scenario.notes() );

    try
    {
      Judge.Verdict verdict = judge.grade(scenario.describeRequest(), turn.getContent(), evidence, rubric);

      return List.of(CheckResult.of("judge", JUDGE, verdict.pass() ? PASS : FAIL, verdict.reason()));
    }
    catch (RuntimeException e)
    {
      return List.of(CheckResult.of("judge", JUDGE, SKIP, "The judge failed: " + e.getMessage()));
    }
  }

  // ---------------------------------------------------------------------------
  // Helpers
  // ---------------------------------------------------------------------------

  /**
   * The section with numbering that isn't data, and code, removed.
   */
  static String prose(String content)
  {
    if (content == null)
    {
      return "";
    }

    String text = NUMBERING.matcher(content.replaceAll("(?s)```.*?```", " ")).replaceAll("$1");

    return splitScale(THRESHOLD.matcher(text).replaceAll("$1$2"));
  }

  /**
   * The total of each column of figures in the markdown tables of a fact
   * ("Residential | $213,929,873.63", "Commercial | $48,228,938.15", ...), as
   * one line of figures. A section that totals a fact's table states a figure
   * no fact does, and that more than two of the fact's figures explain.
   */
  static String columnTotals(String text)
  {
    List<String> totals = new ArrayList<>();
    List<List<String>> rows = new ArrayList<>();

    for (String line : ( text + "\n" ).split("\\R", -1))
    {
      String trimmed = line.trim();

      if (trimmed.startsWith("|"))
      {
        List<String> cells = new ArrayList<>();

        for (String cell : trimmed.replaceAll("^\\||\\|$", "").split("\\|", -1))
        {
          cells.add(cell.trim().replace("*", ""));
        }

        rows.add(cells);
      }
      else if (!rows.isEmpty())
      {
        int columns = rows.stream().mapToInt(List::size).max().orElse(0);

        for (int column = 0; column < columns; column++)
        {
          BigDecimal total = BigDecimal.ZERO;
          int figures = 0;

          for (List<String> row : rows)
          {
            Matcher matcher = column < row.size() ? CELL_NUMBER.matcher(row.get(column)) : null;

            if (matcher != null && matcher.matches())
            {
              BigDecimal figure = new BigDecimal(matcher.group(1).replace(",", ""));
              total = total.add(row.get(column).contains("-") ? figure.negate() : figure);
              figures++;
            }
          }

          if (figures > 2)
          {
            totals.add(total.toPlainString());
          }
        }

        rows.clear();
      }
    }

    return String.join(" ", totals);
  }

  static String splitScale(String text)
  {
    return text == null ? null : SCALE_SUFFIX.matcher(text).replaceAll("$1 ");
  }

  static Pattern headingPattern(String name)
  {
    return Pattern.compile("^" + HEADING_PREFIX + Pattern.quote(name.strip()), Pattern.CASE_INSENSITIVE);
  }

  /**
   * The text before the section's heading, or all of it when there is no
   * heading.
   */
  static String textBeforeHeading(String text, String name)
  {
    Matcher matcher = Pattern.compile(HEADING_PREFIX + Pattern.quote(name.strip()), Pattern.CASE_INSENSITIVE).matcher(text);

    return matcher.find() ? text.substring(0, matcher.start()) : "";
  }

  static boolean isToolInput(String text)
  {
    if (text == null)
    {
      return false;
    }

    String stripped = stripFence(text.strip());

    if (!stripped.startsWith("{"))
    {
      return false;
    }

    try
    {
      JsonNode node = JsonMapper.shared().readTree(stripped);

      return node.isObject();
    }
    catch (RuntimeException e)
    {
      return false;
    }
  }

  private static boolean hitRoundLimit(AttemptRecord attempt)
  {
    return attempt.getError() != null && attempt.getError().fullText().contains(Scorer.TOOL_ROUND_LIMIT);
  }

  private static String stripFence(String text)
  {
    return CODE_FENCE.matcher(text).replaceAll("");
  }

  static String normalize(String text)
  {
    return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[\\u2010-\\u2015\\u2212]", "-").replaceAll("[\\u2018\\u2019]", "'").replaceAll("[\\u201C\\u201D]", "\"").replaceAll("[*_`]", "").replaceAll("\\s+", " ");
  }

  private static String describe(ErrorRecord error)
  {
    if (error == null)
    {
      return "";
    }

    String cause = error.getCauses().isEmpty() ? "" : " (" + String.join("; ", error.getCauses()) + ")";

    return abbreviate(error.getType().substring(error.getType().lastIndexOf('.') + 1) + ": " + error.getMessage() + cause, 300);
  }

  private static String abbreviate(String text, int max)
  {
    if (text == null)
    {
      return "";
    }

    String flat = text.replaceAll("\\s+", " ").strip();

    return flat.length() <= max ? flat : flat.substring(0, max) + "…";
  }
}
