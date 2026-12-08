package net.geoprism.geoai.explorer.eval.record;

import java.util.ArrayList;
import java.util.List;

import net.geoprism.geoai.explorer.eval.run.TokenUsage;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * The saved record of evaluation runs. Every class here is written to
 * {@code runs/<scenario>/<n>.json} and read back in replay mode, so a run can
 * be re-scored or inspected without calling the model again.
 */
public final class Transcript
{
  private Transcript()
  {
  }

  public enum RunStatus {
    PASSED, FAILED, NOT_RUN
  }

  public enum CheckLevel {
    PROTOCOL, DATA, JUDGE
  }

  public enum CheckStatus {
    /** The check passed. */
    PASS,
    /** The check failed; the turn fails unless the check is non-blocking. */
    FAIL,
    /** Worth a look, but doesn't fail the turn (e.g. passed only on retry). */
    WARN,
    /** The check couldn't run (e.g. no judge model configured). */
    SKIP
  }

  /**
   * One run of one scenario: one conversation, every turn in order.
   */
  @Data
  @NoArgsConstructor
  public static class RunRecord
  {
    private String           scenarioId;

    private int              repetition;

    private String           sessionId;

    private String           modelId;

    private String           startedAt;

    private long             millis;

    private RunStatus        status;

    private String           notRunReason;

    private List<TurnRecord> turns = new ArrayList<>();

    public long inputTokens()
    {
      return turns.stream().mapToLong(TurnRecord::inputTokens).sum();
    }

    public long outputTokens()
    {
      return turns.stream().mapToLong(TurnRecord::outputTokens).sum();
    }

    public TokenUsage usage()
    {
      return turns.stream().map(TurnRecord::usage).reduce(TokenUsage.NONE, TokenUsage::plus);
    }
  }

  /**
   * One user message and everything that happened while answering it.
   */
  @Data
  @NoArgsConstructor
  public static class TurnRecord
  {
    /** 1-based position in the scenario. */
    private int                 index;

    private String              user;

    /**
     * True when the scenario pinned this turn's reply: it was not sent to the
     * model, only used as history, and is not scored.
     */
    private boolean             pinned;

    /** What the user would see; null when the turn ended in an error. */
    private String              content;

    private Boolean             mappable;

    private Boolean             ambiguous;

    /** The ambiguous location's name, when the answer asks which one. */
    private String              location;

    /** The validated map statement; null when the answer can't be mapped. */
    private String              mapStatement;

    /** The error the user would see, after ChatService's retries. */
    private ErrorRecord         error;

    private long                millis;

    /** One entry per call to BedrockService.prompt, i.e. per retry. */
    private List<AttemptRecord> attempts = new ArrayList<>();

    private List<CheckResult>   checks   = new ArrayList<>();

    private boolean             passed;

    public long inputTokens()
    {
      return attempts.stream().mapToLong(a -> a.getInputTokens() == null ? 0 : a.getInputTokens()).sum();
    }

    public long outputTokens()
    {
      return attempts.stream().mapToLong(a -> a.getOutputTokens() == null ? 0 : a.getOutputTokens()).sum();
    }

    /**
     * Every token billed for this turn, retries included.
     */
    public TokenUsage usage()
    {
      return attempts.stream().map(AttemptRecord::usage).reduce(TokenUsage.NONE, TokenUsage::plus);
    }

    /**
     * The attempt whose result the user saw: the last one.
     */
    public AttemptRecord finalAttempt()
    {
      return attempts.isEmpty() ? null : attempts.get(attempts.size() - 1);
    }
  }

  /**
   * One call to the chat harness, from the user's message to a final answer or
   * an error.
   */
  @Data
  @NoArgsConstructor
  public static class AttemptRecord
  {
    private int               number;

    /** Conversation messages sent to the harness, history included. */
    private Integer           messageCount;

    private long              millis;

    private List<RoundRecord> rounds = new ArrayList<>();

    private List<ToolRecord>  tools  = new ArrayList<>();

    /** Raw final text from the harness, before the response format parses it. */
    private String            finalText;

    /** Message content after parsing; null when the attempt failed. */
    private String            content;

    private ErrorRecord       error;

    private Integer           inputTokens;

    private Integer           outputTokens;

    private Integer           cacheReadTokens;

    private Integer           cacheWriteTokens;

    public TokenUsage usage()
    {
      return new TokenUsage(TokenUsage.orZero(inputTokens), TokenUsage.orZero(outputTokens), TokenUsage.orZero(cacheReadTokens), TokenUsage.orZero(cacheWriteTokens));
    }

    public boolean succeeded()
    {
      return error == null;
    }
  }

  /**
   * One streamed model response within an attempt.
   */
  @Data
  @NoArgsConstructor
  public static class RoundRecord
  {
    private int                  round;

    private String               stopReason;

    private String               text;

    /** Characters of reasoning content, which isn't part of the answer. */
    private int                  reasoningChars;

    private List<ToolCallRecord> toolCalls = new ArrayList<>();

    private Integer              inputTokens;

    private Integer              outputTokens;

    private Integer              cacheReadTokens;

    private Integer              cacheWriteTokens;

    private long                 millis;
  }

  @Data
  @NoArgsConstructor
  public static class ToolCallRecord
  {
    private String id;

    private String name;

    private String input;
  }

  /**
   * One executed inline tool call and what it returned to the model.
   */
  @Data
  @NoArgsConstructor
  public static class ToolRecord
  {
    private String  id;

    private String  name;

    private String  input;

    private boolean success;

    /** The SPARQL statement, for the query tool. */
    private String  statement;

    /** Number of rows returned, when the result is a JSON array. */
    private Integer rowCount;

    /** The text returned to the model, cut to a readable length. */
    private String  resultText;

    private boolean resultTruncated;

    private long    millis;
  }

  @Data
  @NoArgsConstructor
  public static class ErrorRecord
  {
    private String       type;

    private String       message;

    /** Messages of the cause chain, outermost first. */
    private List<String> causes = new ArrayList<>();

    public static ErrorRecord of(Throwable error)
    {
      ErrorRecord record = new ErrorRecord();
      record.setType(error.getClass().getName());
      record.setMessage(error.getMessage());

      Throwable cause = error.getCause();

      while (cause != null && cause != cause.getCause() && record.getCauses().size() < 10)
      {
        record.getCauses().add(cause.getClass().getSimpleName() + ": " + cause.getMessage());
        cause = cause.getCause();
      }

      return record;
    }

    /**
     * The error message and every cause, for matching on text.
     */
    public String fullText()
    {
      return type + ": " + message + " " + String.join(" ", causes);
    }
  }

  @Data
  @NoArgsConstructor
  public static class CheckResult
  {
    private String      name;

    private CheckLevel  level;

    private CheckStatus status;

    private String      detail;

    public static CheckResult of(String name, CheckLevel level, CheckStatus status, String detail)
    {
      CheckResult result = new CheckResult();
      result.setName(name);
      result.setLevel(level);
      result.setStatus(status);
      result.setDetail(detail);
      return result;
    }
  }
}
