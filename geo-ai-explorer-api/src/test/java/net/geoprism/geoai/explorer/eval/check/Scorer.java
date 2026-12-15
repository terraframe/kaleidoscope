package net.geoprism.geoai.explorer.eval.check;

import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckLevel.DATA;
import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckLevel.JUDGE;
import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckLevel.PROTOCOL;
import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus.FAIL;
import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus.PASS;
import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus.SKIP;
import static net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus.WARN;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.apache.jena.query.QueryFactory;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import net.geoprism.geoai.explorer.core.service.GraphQueryService;
import net.geoprism.geoai.explorer.core.service.ToolService;
import net.geoprism.geoai.explorer.core.service.UngroundedNumbersException;
import net.geoprism.geoai.explorer.core.service.format.SectionedResponseFormat;
import net.geoprism.geoai.explorer.eval.EvalSettings;
import net.geoprism.geoai.explorer.eval.record.Transcript.AttemptRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.CheckResult;
import net.geoprism.geoai.explorer.eval.record.Transcript.CheckStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.ErrorRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RunStatus;
import net.geoprism.geoai.explorer.eval.record.Transcript.ToolRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.TurnRecord;
import net.geoprism.geoai.explorer.eval.scenario.Scenario;
import net.geoprism.geoai.explorer.eval.scenario.Scenario.Expectation;
import net.geoprism.geoai.explorer.eval.scenario.Scenario.NumbersExpectation;

/**
 * Applies the checks to recorded turns. Scoring only reads the transcript, so
 * the same code scores a live run and a replayed one.
 *
 * <p>
 * A turn passes when no protocol or data check fails (judge checks too, when
 * {@link EvalSettings#JUDGE_BLOCKING} is on). A run passes when every turn
 * passes.
 */
public class Scorer
{
  public static final String EMPTY_FINAL_MESSAGE = "without returning a final assistant message";

  public static final String TOOL_ROUND_LIMIT    = "maximum number of tool rounds";

  public static final String UNABLE_TO_ASSIST    = "i am unable to assist";

  /** A location handle the model writes in place of a URI. */
  static final Pattern       LOCATION_HANDLE     = Pattern.compile("\\bloc:\\d+\\b");

  private static final Pattern CODE_FENCE        = Pattern.compile("^```[a-zA-Z]*\\s*|\\s*```$");

  private final ReferenceQueries references;

  private final Judge            judge;

  /**
   * @param references
   *          reference query runner, or null to skip numbers checks
   * @param judge
   *          judge, or null to skip judge checks
   */
  public Scorer(ReferenceQueries references, Judge judge)
  {
    this.references = references;
    this.judge = judge;
  }

  public void score(Scenario scenario, RunRecord run)
  {
    if (run.getStatus() == RunStatus.NOT_RUN)
    {
      return;
    }

    boolean passed = true;

    for (TurnRecord turn : run.getTurns())
    {
      if (turn.isPinned())
      {
        // Not sent to the model: history only.
        turn.setPassed(true);
        continue;
      }

      Scenario.Turn script = scenario.turns().get(turn.getIndex() - 1);

      score(script.expect(), turn);

      passed &= turn.isPassed();
    }

    // A run that stopped early (e.g. out of budget) never passes.
    passed &= run.getTurns().size() == scenario.turns().size();

    run.setStatus(passed ? RunStatus.PASSED : RunStatus.FAILED);
  }

  public void score(Expectation expect, TurnRecord turn)
  {
    List<CheckResult> checks = new ArrayList<>();

    checks.addAll(protocolChecks(expect, turn));
    checks.addAll(dataChecks(expect, turn));
    checks.addAll(judgeChecks(expect, turn));

    turn.setChecks(checks);
    turn.setPassed(checks.stream().noneMatch(check -> check.getStatus() == FAIL && ( check.getLevel() != JUDGE || EvalSettings.JUDGE_BLOCKING )));
  }

  /**
   * A short label for why a turn failed, used to group failures in the
   * report: the first failed check, with the empty-final-message case split
   * out because it's the most common one.
   */
  public static String failureType(TurnRecord turn)
  {
    // Specific causes first: a leaked tool call or an unparseable final text
    // usually surfaces as a final-message error too.
    Map<String, String> specific = new LinkedHashMap<>();
    specific.put("no-leaked-tool-call", "leaked-tool-call");
    specific.put("format-valid", "format-invalid");
    specific.put("tool-rounds", "tool-round-limit");
    specific.put("no-handle-leak", "handle-leak");
    specific.put("grounded-numbers", "ungrounded-numbers");

    for (Map.Entry<String, String> entry : specific.entrySet())
    {
      if (turn.getChecks().stream().anyMatch(c -> c.getName().equals(entry.getKey()) && c.getStatus() == FAIL))
      {
        return entry.getValue();
      }
    }

    for (CheckResult check : turn.getChecks())
    {
      if (check.getStatus() == FAIL && ( check.getLevel() != JUDGE || EvalSettings.JUDGE_BLOCKING ))
      {
        if (check.getName().equals("final-message") && turn.getError() != null)
        {
          String text = turn.getError().fullText();

          if (text.contains(EMPTY_FINAL_MESSAGE))
          {
            return "empty-final-message";
          }

          if (text.contains(TOOL_ROUND_LIMIT))
          {
            return "tool-round-limit";
          }

          if (isSchemaError(turn.getError()))
          {
            return "format-invalid";
          }

          if (text.contains("Timeout"))
          {
            return "timeout";
          }

          return "error";
        }

        return check.getName();
      }
    }

    return null;
  }

  // ---------------------------------------------------------------------------
  // Protocol
  // ---------------------------------------------------------------------------

  List<CheckResult> protocolChecks(Expectation expect, TurnRecord turn)
  {
    List<CheckResult> checks = new ArrayList<>();
    List<AttemptRecord> attempts = turn.getAttempts();
    List<AttemptRecord> earlier = attempts.isEmpty() ? List.of() : attempts.subList(0, attempts.size() - 1);

    // final-message
    if (turn.getError() != null)
    {
      checks.add(CheckResult.of("final-message", PROTOCOL, FAIL, describe(turn.getError())));
    }
    else if (turn.getContent() == null || turn.getContent().isBlank())
    {
      checks.add(CheckResult.of("final-message", PROTOCOL, FAIL, "The answer was blank"));
    }
    else
    {
      checks.add(CheckResult.of("final-message", PROTOCOL, PASS, null));
    }

    // no-leaked-tool-call: in the answer, or in the raw final text of the
    // last attempt (a leak there breaks PromptResponse parsing)
    AttemptRecord lastAttempt = turn.finalAttempt();

    if (LeakedToolCallDetector.isLeakedToolCall(turn.getContent()))
    {
      checks.add(CheckResult.of("no-leaked-tool-call", PROTOCOL, FAIL, "The answer is tool input, not a result: " + abbreviate(turn.getContent(), 200)));
    }
    else if (turn.getError() != null && lastAttempt != null && isLeakedAttempt(lastAttempt))
    {
      checks.add(CheckResult.of("no-leaked-tool-call", PROTOCOL, FAIL, "The final text was tool input, not a result: " + abbreviate(lastAttempt.getFinalText(), 200)));
    }
    else
    {
      long leakedEarlier = earlier.stream().filter(Scorer::isLeakedAttempt).count();

      checks.add(leakedEarlier > 0 ? CheckResult.of("no-leaked-tool-call", PROTOCOL, WARN, leakedEarlier + " earlier attempt(s) leaked a tool call") : CheckResult.of("no-leaked-tool-call", PROTOCOL, PASS, null));
    }

    // format-valid: the raw final text must be in the response format the
    // model was asked for: sections for gpt-oss, a JSON object otherwise
    String formatProblem = lastAttempt == null ? null : formatProblem(lastAttempt);
    long formatEarlier = earlier.stream().filter(a -> formatProblem(a) != null).count();

    if (formatProblem != null)
    {
      checks.add(CheckResult.of("format-valid", PROTOCOL, FAIL, "The final text is not in the response format: " + formatProblem));
    }
    else if (formatEarlier > 0)
    {
      checks.add(CheckResult.of("format-valid", PROTOCOL, WARN, "The final text was not in the response format on " + formatEarlier + " earlier attempt(s)"));
    }
    else
    {
      checks.add(CheckResult.of("format-valid", PROTOCOL, PASS, null));
    }

    // no-reasoning-leak: the sectioned parser drops reasoning written before
    // the ANSWER section, so users don't see it, but it shows how often the
    // model ignores the format
    int leakedChars = lastAttempt == null ? 0 : leakedReasoningChars(lastAttempt.getFinalText());

    checks.add(leakedChars > 0 ? CheckResult.of("no-reasoning-leak", PROTOCOL, WARN, "The parser dropped " + leakedChars + " characters of reasoning before the answer: " + abbreviate(lastAttempt.getFinalText(), 160)) : CheckResult.of("no-reasoning-leak", PROTOCOL, PASS, null));

    // no-handle-leak: every loc:N handle must have been turned back into a
    // link before the user sees the answer
    Matcher handle = turn.getContent() == null ? null : LOCATION_HANDLE.matcher(turn.getContent());

    checks.add(handle != null && handle.find() ? CheckResult.of("no-handle-leak", PROTOCOL, FAIL, "The answer contains an unresolved location handle: " + handle.group()) : CheckResult.of("no-handle-leak", PROTOCOL, PASS, null));

    // tool-rounds
    checks.add(retryAware("tool-rounds", turn, earlier, a -> a.getError() != null && a.getError().fullText().contains(TOOL_ROUND_LIMIT), "Hit the tool round limit"));

    // tool-errors: the model can recover from a bad query, so this only warns
    AttemptRecord last = turn.finalAttempt();

    List<ToolRecord> failedTools = last == null ? List.of() : last.getTools().stream().filter(t -> !t.isSuccess()).toList();

    checks.add(failedTools.isEmpty() ? CheckResult.of("tool-errors", PROTOCOL, PASS, null) : CheckResult.of("tool-errors", PROTOCOL, WARN, failedTools.size() + " tool call(s) failed: " + failedTools.stream().map(t -> t.getName() + ": " + abbreviate(t.getResultText(), 160)).collect(Collectors.joining("; "))));

    // grounded-numbers: an answer given without any tool whose numbers come
    // from nowhere (BedrockService rejects it, and ChatService retries)
    checks.add(retryAware("grounded-numbers", turn, earlier, Scorer::isUngroundedAttempt, "Answered without running a tool, with numbers that have no source"));

    // first-attempt: retries hide failures from users, so record them
    if (attempts.size() > 1)
    {
      String reasons = earlier.stream().map(a -> a.getError() != null ? describe(a.getError()) : "attempt " + a.getNumber() + " was rejected").collect(Collectors.joining("; "));

      checks.add(CheckResult.of("first-attempt", PROTOCOL, WARN, "Needed " + attempts.size() + " attempts: " + reasons));
    }
    else
    {
      checks.add(CheckResult.of("first-attempt", PROTOCOL, PASS, null));
    }

    // no-refusal
    if (turn.getContent() != null && turn.getContent().toLowerCase(Locale.ROOT).contains(UNABLE_TO_ASSIST))
    {
      checks.add(CheckResult.of("no-refusal", PROTOCOL, FAIL, "The agent said it was unable to assist"));
    }
    else
    {
      checks.add(CheckResult.of("no-refusal", PROTOCOL, PASS, null));
    }

    // latency
    int limit = expect.maxSeconds() != null ? expect.maxSeconds() : EvalSettings.MAX_TURN_SECONDS;

    checks.add(turn.getMillis() > limit * 1000L ? CheckResult.of("latency", PROTOCOL, FAIL, "Took " + turn.getMillis() / 1000 + " s; limit " + limit + " s") : CheckResult.of("latency", PROTOCOL, PASS, null));

    return checks;
  }

  private static CheckResult retryAware(String name, TurnRecord turn, List<AttemptRecord> earlier, java.util.function.Predicate<AttemptRecord> failed, String message)
  {
    AttemptRecord last = turn.finalAttempt();

    if (last != null && failed.test(last))
    {
      return CheckResult.of(name, PROTOCOL, FAIL, message + ": " + describe(last.getError()));
    }

    long count = earlier.stream().filter(failed).count();

    if (count > 0)
    {
      return CheckResult.of(name, PROTOCOL, WARN, message + " on " + count + " earlier attempt(s)");
    }

    return CheckResult.of(name, PROTOCOL, PASS, null);
  }

  static boolean isUngroundedAttempt(AttemptRecord attempt)
  {
    return attempt.getError() != null && UngroundedNumbersException.class.getName().equals(attempt.getError().getType());
  }

  static boolean isLeakedAttempt(AttemptRecord attempt)
  {
    if (LeakedToolCallDetector.isLeakedToolCall(attempt.getContent()))
    {
      return true;
    }

    // Raw structured output is always a JSON object, so only tool-input
    // shapes count as a leak there.
    return attempt.getFinalText() != null && LeakedToolCallDetector.isToolInput(attempt.getFinalText());
  }

  /**
   * Why an attempt's output isn't in the response format, or null when it is
   * (or when the attempt never produced final text). Text that starts with
   * {@code {} is checked as a JSON PromptResponse; anything else must have an
   * ANSWER section.
   */
  static String formatProblem(AttemptRecord attempt)
  {
    if (attempt.getError() != null && isSchemaError(attempt.getError()))
    {
      return describe(attempt.getError());
    }

    String text = attempt.getFinalText();

    if (text == null)
    {
      return null;
    }

    String trimmed = stripCodeFence(text);

    if (!trimmed.startsWith("{"))
    {
      return SectionedResponseFormat.answerStart(trimmed) < 0 ? "no ANSWER section: " + abbreviate(text, 120) : null;
    }

    try
    {
      JsonNode node = JsonMapper.shared().readTree(text);

      if (!node.isObject())
      {
        return "not a JSON object";
      }

      if (!node.path("text").isString())
      {
        return "no \"text\" string; keys: " + node.propertyNames();
      }

      return null;
    }
    catch (RuntimeException e)
    {
      return "not JSON: " + abbreviate(text, 120);
    }
  }

  /**
   * Characters of reasoning before the ANSWER section, which the sectioned
   * parser drops; 0 when there are none.
   */
  static int leakedReasoningChars(String finalText)
  {
    if (finalText == null)
    {
      return 0;
    }

    String trimmed = stripCodeFence(finalText);

    if (trimmed.startsWith("{"))
    {
      return 0;
    }

    int start = SectionedResponseFormat.answerStart(trimmed);

    return start > 0 ? trimmed.substring(0, start).strip().length() : 0;
  }

  private static String stripCodeFence(String text)
  {
    return CODE_FENCE.matcher(text.trim()).replaceAll("").trim();
  }

  static boolean isSchemaError(ErrorRecord error)
  {
    String text = error.fullText();

    return text.contains("tools.jackson") || text.contains("com.fasterxml.jackson") || text.contains("JacksonException") || text.contains("MismatchedInput") || text.contains("JsonParseException") || text.contains("StreamReadException") || text.contains("DatabindException");
  }

  // ---------------------------------------------------------------------------
  // Data
  // ---------------------------------------------------------------------------

  List<CheckResult> dataChecks(Expectation expect, TurnRecord turn)
  {
    List<CheckResult> checks = new ArrayList<>();

    AttemptRecord last = turn.finalAttempt();
    List<ToolRecord> tools = last == null ? List.of() : last.getTools();
    String content = turn.getContent();

    for (String tool : expect.toolCalled())
    {
      boolean called = tools.stream().anyMatch(t -> t.getName().equals(tool));

      checks.add(CheckResult.of("tool-called:" + tool, DATA, called ? PASS : FAIL, called ? null : "The " + tool + " tool was not called. Called: " + toolNames(tools)));
    }

    for (String tool : expect.toolNotCalled())
    {
      boolean called = tools.stream().anyMatch(t -> t.getName().equals(tool));

      checks.add(CheckResult.of("tool-not-called:" + tool, DATA, called ? FAIL : PASS, called ? "The " + tool + " tool was called" : null));
    }

    if (!expect.mentions().isEmpty())
    {
      String normalized = normalize(content);

      List<String> missing = expect.mentions().stream().filter(m -> !normalized.contains(normalize(m))).toList();

      checks.add(missing.isEmpty() ? CheckResult.of("mentions", DATA, PASS, null) : CheckResult.of("mentions", DATA, FAIL, "Missing: " + missing));
    }

    if (expect.numbers() != null)
    {
      checks.add(numbersCheck(expect.numbers(), content));
    }

    if (Boolean.TRUE.equals(expect.sparqlValid()))
    {
      checks.add(sparqlCheck(tools));
    }

    if (expect.mapStatement() != null && turn.getError() == null)
    {
      boolean has = turn.getMapStatement() != null;

      if (expect.mapStatement())
      {
        checks.add(CheckResult.of("map-statement", DATA, has ? PASS : FAIL, has ? null : "Expected a map statement; the answer can't be shown on the map"));
      }
      else
      {
        checks.add(CheckResult.of("map-statement", DATA, has ? FAIL : PASS, has ? "Expected no map statement, got: " + abbreviate(turn.getMapStatement(), 200) : null));
      }
    }

    // map-objects: the map statement, run the way the map runs it, returns
    // exactly the reference query's objects
    if (!expect.mapObjects().isEmpty() && turn.getError() == null && turn.getMapStatement() != null)
    {
      checks.add(mapObjectsCheck(expect.mapObjects(), turn.getMapStatement()));
    }

    // ambiguous: the response's flag, which the UI uses to show a picker
    if (expect.ambiguous() != null && turn.getError() == null)
    {
      boolean asked = Boolean.TRUE.equals(turn.getAmbiguous());

      if (asked == expect.ambiguous())
      {
        checks.add(CheckResult.of("ambiguous", DATA, PASS, null));
      }
      else
      {
        String detail = expect.ambiguous() ? "Expected the answer to ask which object the user meant; it answered instead: " : "Expected an answer; it asked the user to choose instead (location: " + turn.getLocation() + "): ";

        checks.add(CheckResult.of("ambiguous", DATA, FAIL, detail + abbreviate(turn.getContent(), 200)));
      }
    }

    return checks;
  }

  CheckResult numbersCheck(NumbersExpectation numbers, String content)
  {
    CheckResult result = numbersCheck("numbers:" + numbers.ref(), numbers, content);

    if (result.getStatus() != FAIL || numbers.orColumns() == null)
    {
      return result;
    }

    CheckResult alternative = numbersCheck("numbers:" + numbers.ref(), numbers.alternative(), content);

    if (alternative.getStatus() == PASS)
    {
      return alternative;
    }

    return CheckResult.of(result.getName(), DATA, FAIL, result.getDetail() + ". Or columns " + numbers.orColumns() + ": " + alternative.getDetail());
  }

  private CheckResult numbersCheck(String name, NumbersExpectation numbers, String content)
  {
    if (references == null)
    {
      return CheckResult.of(name, DATA, SKIP, "No test data available for reference queries");
    }

    if (content == null)
    {
      return CheckResult.of(name, DATA, FAIL, "No answer to check");
    }

    ReferenceQueries.Expected expected;

    try
    {
      expected = references.expected(numbers);
    }
    catch (RuntimeException e)
    {
      return CheckResult.of(name, DATA, FAIL, "Reference query failed: " + e.getMessage());
    }

    if (expected.numbers().isEmpty() && expected.texts().isEmpty())
    {
      return CheckResult.of(name, DATA, FAIL, "Reference query returned no values (" + expected.rowCount() + " rows); fix the query or its filters");
    }

    List<NumberExtractor.Candidate> candidates = NumberExtractor.extract(content);

    List<String> found = new ArrayList<>();
    List<String> missing = new ArrayList<>();

    for (Double value : expected.numbers())
    {
      ( NumberExtractor.contains(candidates, value, numbers.tolerance()) ? found : missing ).add(format(value));
    }

    String normalized = normalize(content);

    for (String text : expected.texts())
    {
      ( normalized.contains(normalize(text)) ? found : missing ).add('"' + text + '"');
    }

    boolean pass = numbers.matchAll() ? missing.isEmpty() : !found.isEmpty();

    String detail = pass ? null : "Missing " + missing + ( found.isEmpty() ? "" : "; found " + found ) + "; numbers in answer: " + candidates.stream().map(NumberExtractor.Candidate::text).distinct().limit(40).toList();

    return CheckResult.of(name, DATA, pass ? PASS : FAIL, detail);
  }

  static CheckResult sparqlCheck(List<ToolRecord> tools)
  {
    List<ToolRecord> queries = tools.stream().filter(t -> ToolService.QUERY_TOOL.equals(t.getName())).toList();

    if (queries.isEmpty())
    {
      return CheckResult.of("sparql-valid", DATA, SKIP, "No SPARQL queries were run");
    }

    // The last query is the one the answer rests on. A problem with an
    // earlier one that the model then recovered from is only a warning.
    ToolRecord last = queries.get(queries.size() - 1);
    String lastProblem = sparqlProblem(last);

    if (lastProblem != null)
    {
      return CheckResult.of("sparql-valid", DATA, FAIL, lastProblem);
    }

    List<String> earlier = queries.subList(0, queries.size() - 1).stream().map(Scorer::sparqlProblem).filter(p -> p != null).toList();

    return earlier.isEmpty() ? CheckResult.of("sparql-valid", DATA, PASS, null) : CheckResult.of("sparql-valid", DATA, WARN, "Recovered from: " + String.join("; ", earlier));
  }

  /**
   * What is wrong with a query the model ran, or null when nothing is.
   */
  private static String sparqlProblem(ToolRecord query)
  {
    if (query.getStatement() == null)
    {
      return "query " + query.getId() + " has no statement";
    }

    try
    {
      QueryFactory.create(query.getStatement());
    }
    catch (RuntimeException e)
    {
      return "query " + query.getId() + " does not parse: " + e.getMessage();
    }

    if (!query.isSuccess())
    {
      return "query " + query.getId() + " failed: " + abbreviate(query.getResultText(), 160);
    }

    if (query.getRowCount() != null && query.getRowCount() == 0)
    {
      return "query " + query.getId() + " returned no rows";
    }

    return null;
  }

  // ---------------------------------------------------------------------------
  // Judge
  // ---------------------------------------------------------------------------

  List<CheckResult> judgeChecks(Expectation expect, TurnRecord turn)
  {
    if (expect.judge() == null || expect.judge().isBlank())
    {
      return List.of();
    }

    if (judge == null)
    {
      return List.of(CheckResult.of("judge", JUDGE, SKIP, "No judge model configured (EvalSettings.JUDGE_MODEL_ID)"));
    }

    if (turn.getContent() == null)
    {
      return List.of(CheckResult.of("judge", JUDGE, FAIL, "No answer to grade"));
    }

    try
    {
      AttemptRecord last = turn.finalAttempt();

      String evidence = last == null ? "" : last.getTools().stream().map(t -> t.getName() + " " + abbreviate(t.getInput(), 1000) + " -> " + abbreviate(t.getResultText(), 2000)).collect(Collectors.joining("\n\n"));

      Judge.Verdict verdict = judge.grade(turn.getUser(), turn.getContent(), evidence, expect.judge());

      CheckStatus status = verdict.pass() ? PASS : FAIL;

      return List.of(CheckResult.of("judge", JUDGE, status, verdict.reason()));
    }
    catch (RuntimeException e)
    {
      return List.of(CheckResult.of("judge", JUDGE, SKIP, "Judge call failed: " + e.getMessage()));
    }
  }

  // ---------------------------------------------------------------------------
  // Helpers
  // ---------------------------------------------------------------------------

  static String normalize(String text)
  {
    if (text == null)
    {
      return "";
    }

    // Models write no-break, narrow no-break and thin spaces ("SINGLE\u202FFAMILY")
    // and non-breaking hyphens ("land\u2011use"); \s and - don't match them.
    String plain = text.replaceAll("[\\u00A0\\u2007\\u2009\\u202F]", " ").replaceAll("[\\u2010\\u2011]", "-");

    return plain.toLowerCase(Locale.ROOT).replaceAll("[*_`]", "").replaceAll("\\s+", " ").trim();
  }

  static String describe(ErrorRecord error)
  {
    if (error == null)
    {
      return "";
    }

    String root = error.getCauses().isEmpty() ? "" : " (caused by " + error.getCauses().get(error.getCauses().size() - 1) + ")";

    return error.getType().substring(error.getType().lastIndexOf('.') + 1) + ": " + error.getMessage() + root;
  }

  static String abbreviate(String text, int max)
  {
    if (text == null)
    {
      return "";
    }

    String flat = text.replaceAll("\\s+", " ");

    return flat.length() <= max ? flat : flat.substring(0, max) + "...";
  }

  private static String toolNames(List<ToolRecord> tools)
  {
    return tools.isEmpty() ? "none" : tools.stream().map(ToolRecord::getName).distinct().collect(Collectors.joining(", "));
  }

  private static String format(double value)
  {
    return value == Math.rint(value) && Math.abs(value) < 1e15 ? String.format(Locale.ROOT, "%,d", (long) value) : String.format(Locale.ROOT, "%,.2f", value);
  }

  /**
   * Runs a map statement through the projection the map applies to it
   * (GraphQueryService.normalizeLocationStatement) and compares the objects it
   * returns with those of each reference query: it passes when they are
   * exactly those of one.
   */
  private CheckResult mapObjectsCheck(List<String> refs, String mapStatement)
  {
    java.util.Set<String> actual;

    try
    {
      actual = references.urisOf(new GraphQueryService().normalizeLocationStatement(mapStatement));
    }
    catch (RuntimeException e)
    {
      return CheckResult.of("map-objects", DATA, FAIL, "The map statement failed on the test data: " + abbreviate(String.valueOf(e.getMessage()), 200));
    }

    List<String> differences = new ArrayList<>();

    for (String ref : refs)
    {
      java.util.Set<String> expected = references.uris(ref);

      if (actual.equals(expected))
      {
        return CheckResult.of("map-objects", DATA, PASS, null);
      }

      long missing = expected.stream().filter(uri -> !actual.contains(uri)).count();
      long extra = actual.stream().filter(uri -> !expected.contains(uri)).count();

      differences.add(ref + " has " + expected.size() + ": " + missing + " missing, " + extra + " extra");
    }

    return CheckResult.of("map-objects", DATA, FAIL, "The map shows " + actual.size() + " object(s); " + String.join("; ", differences));
  }

}
