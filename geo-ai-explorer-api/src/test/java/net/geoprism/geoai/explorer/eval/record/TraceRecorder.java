package net.geoprism.geoai.explorer.eval.record;

import net.geoprism.geoai.explorer.core.model.Message;
import net.geoprism.geoai.explorer.core.service.HarnessTraceListener;
import net.geoprism.geoai.explorer.eval.record.Transcript.AttemptRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.ErrorRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.RoundRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.ToolCallRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.ToolRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.TurnRecord;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Records what BedrockService does while a turn is being answered. The runner
 * calls {@link #beginTurn} before sending a message and {@link #endTurn}
 * after; everything the harness does in between (every retry, round and tool
 * call) lands in that turn's record.
 *
 * State is per thread: ChatService's retries and BedrockService's tool loop
 * both run on the caller's thread, so parallel runs don't mix.
 */
public class TraceRecorder implements HarnessTraceListener
{
  /** Tool results longer than this are cut in the transcript. */
  public static final int                 MAX_RESULT_CHARS = 20_000;

  private final ThreadLocal<TurnRecord>    turn             = new ThreadLocal<>();

  private final ThreadLocal<AttemptRecord> attempt          = new ThreadLocal<>();

  private final ThreadLocal<Long>          attemptStart     = new ThreadLocal<>();

  public void beginTurn(TurnRecord record)
  {
    turn.set(record);
    attempt.remove();
  }

  public TurnRecord endTurn()
  {
    closeAttempt();

    TurnRecord record = turn.get();
    turn.remove();
    return record;
  }

  @Override
  public void onInvocationStart(String sessionId, int messageCount)
  {
    openAttempt();

    AttemptRecord current = currentAttempt();

    if (current != null)
    {
      current.setMessageCount(messageCount);
    }
  }

  @Override
  public void onRound(RoundTrace trace)
  {
    AttemptRecord current = currentAttempt();

    if (current == null)
    {
      return;
    }

    RoundRecord round = new RoundRecord();
    round.setRound(trace.round());
    round.setStopReason(trace.stopReason());
    round.setText(trace.text());
    round.setReasoningChars(trace.reasoningChars());
    round.setInputTokens(trace.inputTokens());
    round.setOutputTokens(trace.outputTokens());
    round.setCacheReadTokens(trace.cacheReadTokens());
    round.setCacheWriteTokens(trace.cacheWriteTokens());
    round.setMillis(trace.millis());

    for (ToolCallTrace call : trace.toolCalls())
    {
      ToolCallRecord record = new ToolCallRecord();
      record.setId(call.toolUseId());
      record.setName(call.name());
      record.setInput(call.input());
      round.getToolCalls().add(record);
    }

    current.getRounds().add(round);
    current.setInputTokens(add(current.getInputTokens(), trace.inputTokens()));
    current.setOutputTokens(add(current.getOutputTokens(), trace.outputTokens()));
    current.setCacheReadTokens(add(current.getCacheReadTokens(), trace.cacheReadTokens()));
    current.setCacheWriteTokens(add(current.getCacheWriteTokens(), trace.cacheWriteTokens()));
  }

  @Override
  public void onToolExecuted(ToolExecutionTrace trace)
  {
    AttemptRecord current = currentAttempt();

    if (current == null)
    {
      return;
    }

    ToolRecord record = new ToolRecord();
    record.setId(trace.toolUseId());
    record.setName(trace.name());
    record.setInput(trace.input());
    record.setSuccess(trace.success());
    record.setStatement(trace.statement());
    record.setRowCount(rowCount(trace.resultText()));
    record.setMillis(trace.millis());

    String text = trace.resultText();

    if (text != null && text.length() > MAX_RESULT_CHARS)
    {
      record.setResultText(text.substring(0, MAX_RESULT_CHARS));
      record.setResultTruncated(true);
    }
    else
    {
      record.setResultText(text);
    }

    current.getTools().add(record);
  }

  @Override
  public void onInvocationEnd(String finalText, Throwable error)
  {
    AttemptRecord current = currentAttempt();

    if (current != null)
    {
      current.setFinalText(finalText);

      // The chat path also reports the failure through onPromptFailure, which
      // replaces this. The report section writer reports only a section it
      // rejects (for ungrounded figures) that way; its other retries are only
      // told apart by the error each harness call ended with.
      if (error != null && current.getError() == null)
      {
        current.setError(ErrorRecord.of(error));
      }
    }
  }

  @Override
  public void onPromptSuccess(Message message)
  {
    AttemptRecord current = currentOrNewAttempt();

    if (current != null)
    {
      current.setContent(message.getContent());
      closeAttempt();
    }
  }

  @Override
  public void onPromptFailure(Throwable error)
  {
    AttemptRecord current = currentOrNewAttempt();

    if (current != null)
    {
      current.setError(ErrorRecord.of(error));
      closeAttempt();
    }
  }

  private void openAttempt()
  {
    closeAttempt();

    TurnRecord record = turn.get();

    if (record == null)
    {
      return;
    }

    AttemptRecord next = new AttemptRecord();
    next.setNumber(record.getAttempts().size() + 1);
    record.getAttempts().add(next);

    attempt.set(next);
    attemptStart.set(System.currentTimeMillis());
  }

  private void closeAttempt()
  {
    AttemptRecord current = attempt.get();

    if (current != null)
    {
      Long start = attemptStart.get();
      current.setMillis(start == null ? 0 : System.currentTimeMillis() - start);
    }

    attempt.remove();
    attemptStart.remove();
  }

  private AttemptRecord currentAttempt()
  {
    return attempt.get();
  }

  /**
   * A prompt can fail before the harness is invoked (e.g. bad configuration);
   * it still counts as an attempt.
   */
  private AttemptRecord currentOrNewAttempt()
  {
    if (attempt.get() == null)
    {
      openAttempt();
    }

    return attempt.get();
  }

  private static Integer add(Integer total, Integer value)
  {
    if (value == null)
    {
      return total;
    }

    return total == null ? value : total + value;
  }

  static Integer rowCount(String resultText)
  {
    if (resultText == null || !resultText.stripLeading().startsWith("["))
    {
      return null;
    }

    try
    {
      JsonNode node = JsonMapper.shared().readTree(resultText);

      return node.isArray() ? node.size() : null;
    }
    catch (RuntimeException e)
    {
      return null;
    }
  }
}
