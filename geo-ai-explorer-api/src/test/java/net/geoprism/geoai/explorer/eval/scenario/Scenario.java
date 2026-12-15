package net.geoprism.geoai.explorer.eval.scenario;

import java.util.List;
import java.util.Map;

import net.geoprism.geoai.explorer.eval.EvalSettings;

/**
 * A scripted conversation: the user turns, in order, and what each answer
 * must satisfy. Loaded from {@code llm-eval/scenarios/<category>/<name>.yaml}.
 *
 * @param id
 *          {@code <category>/<name>}, matching the file path
 * @param passRate
 *          overrides the category's threshold when set
 * @param repetitions
 *          overrides {@link EvalSettings#repetitionsFor} when set
 */
public record Scenario(String id, String description, List<String> tags, Double passRate, Integer repetitions, List<Turn> turns)
{
  public Scenario
  {
    tags = tags == null ? List.of() : List.copyOf(tags);
    turns = turns == null ? List.of() : List.copyOf(turns);
  }

  /**
   * One user message and the checks on the answer to it.
   *
   * @param assistant
   *          a pinned reply: the turn is not sent to the model, and the user
   *          text and this reply become history for the later turns. Lets a
   *          scenario reach a late, failing turn without paying for the
   *          earlier ones. A pinned turn has no checks.
   */
  public record Turn(String user, String assistant, Expectation expect)
  {
    public Turn
    {
      expect = expect == null ? Expectation.NONE : expect;
    }

    public Turn(String user, Expectation expect)
    {
      this(user, null, expect);
    }

    public boolean pinned()
    {
      return assistant != null;
    }
  }

  /**
   * Turn-specific checks. Protocol checks run on every turn regardless.
   *
   * @param toolCalled
   *          tools that must be called while answering
   * @param toolNotCalled
   *          tools that must not be called
   * @param mentions
   *          strings the answer must contain (case and whitespace ignored)
   * @param numbers
   *          values from a reference query the answer must contain
   * @param sparqlValid
   *          every SPARQL query the model ran must parse and return rows
   * @param judge
   *          a rubric for the judge model
   * @param maxSeconds
   *          overrides {@link EvalSettings#MAX_TURN_SECONDS}
   * @param mapStatement
   *          true: the answer must come with a valid map statement (it can be
   *          shown on the map); false: it must not (e.g. a comparison)
   * @param ambiguous
   *          true: the answer must ask the user to choose between several
   *          matching objects (the response's ambiguous flag, which drives
   *          the UI's picker); false: it must not
   * @param mapObjects
   *          reference queries ({@code llm-eval/references/<ref>.rq}): the
   *          map statement, run on the test data the way the map runs it,
   *          must return exactly the ?uri values of one of them
   */
  public record Expectation(List<String> toolCalled, List<String> toolNotCalled, List<String> mentions, NumbersExpectation numbers, Boolean sparqlValid, String judge, Integer maxSeconds, Boolean mapStatement, Boolean ambiguous, List<String> mapObjects)
  {
    public static final Expectation NONE = new Expectation(null, null, null, null, null, null, null, null, null, null);

    public Expectation
    {
      toolCalled = toolCalled == null ? List.of() : List.copyOf(toolCalled);
      toolNotCalled = toolNotCalled == null ? List.of() : List.copyOf(toolNotCalled);
      mentions = mentions == null ? List.of() : List.copyOf(mentions);
      mapObjects = mapObjects == null ? List.of() : List.copyOf(mapObjects);
    }

    public Expectation(List<String> toolCalled, List<String> toolNotCalled, List<String> mentions, NumbersExpectation numbers, Boolean sparqlValid, String judge, Integer maxSeconds)
    {
      this(toolCalled, toolNotCalled, mentions, numbers, sparqlValid, judge, maxSeconds, null, null, null);
    }

    public Expectation(List<String> toolCalled, List<String> toolNotCalled, List<String> mentions, NumbersExpectation numbers, Boolean sparqlValid, String judge, Integer maxSeconds, Boolean mapStatement)
    {
      this(toolCalled, toolNotCalled, mentions, numbers, sparqlValid, judge, maxSeconds, mapStatement, null, null);
    }

    public Expectation(List<String> toolCalled, List<String> toolNotCalled, List<String> mentions, NumbersExpectation numbers, Boolean sparqlValid, String judge, Integer maxSeconds, Boolean mapStatement, Boolean ambiguous)
    {
      this(toolCalled, toolNotCalled, mentions, numbers, sparqlValid, judge, maxSeconds, mapStatement, ambiguous, null);
    }
  }

  /**
   * Values the answer must contain, taken from the rows of a reference query
   * run against the test data.
   *
   * @param ref
   *          the reference query: {@code llm-eval/references/<ref>.rq}
   * @param columns
   *          numeric columns to take values from; every numeric column when
   *          left out, none when {@code []} (to check only
   *          {@code textColumns})
   * @param textColumns
   *          string columns whose values must also be mentioned, e.g. a land
   *          use label
   * @param where
   *          only rows whose columns equal these values
   * @param limit
   *          only the first N rows (after {@code where})
   * @param tolerance
   *          allowed difference as a fraction of the expected value
   * @param match
   *          {@code all} (default): every value must appear; {@code any}: at
   *          least one must
   * @param orColumns
   *          another acceptable set of columns: the check also passes when
   *          the answer has these values instead, e.g. a total instead of its
   *          parts. Same {@code where}, {@code limit}, {@code tolerance} and
   *          {@code match}; {@code textColumns} apply to both.
   */
  public record NumbersExpectation(String ref, List<String> columns, List<String> textColumns, Map<String, String> where, Integer limit, Double tolerance, String match, List<String> orColumns)
  {
    public NumbersExpectation
    {
      // null and [] differ: null takes every numeric column, [] takes none.
      columns = columns == null ? null : List.copyOf(columns);
      orColumns = orColumns == null ? null : List.copyOf(orColumns);
      textColumns = textColumns == null ? List.of() : List.copyOf(textColumns);
      where = where == null ? Map.of() : Map.copyOf(where);
      tolerance = tolerance == null ? EvalSettings.DEFAULT_TOLERANCE : tolerance;
      match = match == null ? "all" : match;
    }

    public NumbersExpectation(String ref, List<String> columns, List<String> textColumns, Map<String, String> where, Integer limit, Double tolerance, String match)
    {
      this(ref, columns, textColumns, where, limit, tolerance, match, null);
    }

    public boolean matchAll()
    {
      return !"any".equalsIgnoreCase(match);
    }

    /**
     * This expectation with {@link #orColumns} as its columns.
     */
    public NumbersExpectation alternative()
    {
      return new NumbersExpectation(ref, orColumns, textColumns, where, limit, tolerance, match, null);
    }
  }

  /**
   * The scenario's top-level folder: demo, repro, capability or stress.
   */
  public String category()
  {
    int slash = id.indexOf('/');

    return slash > 0 ? id.substring(0, slash) : "";
  }

  public double threshold()
  {
    return passRate != null ? passRate : EvalSettings.passRateFor(category());
  }

  public int repetitionCount()
  {
    return repetitions != null ? repetitions : EvalSettings.repetitionsFor(category());
  }

  /**
   * The turns sent to the model, i.e. not pinned.
   */
  public long liveTurnCount()
  {
    return turns.stream().filter(turn -> !turn.pinned()).count();
  }

  /**
   * Report-only scenarios (threshold 0) never fail the build.
   */
  public boolean reportOnly()
  {
    return threshold() <= 0;
  }
}
