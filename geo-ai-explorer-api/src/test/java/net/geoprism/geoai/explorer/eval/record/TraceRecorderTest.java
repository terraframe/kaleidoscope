package net.geoprism.geoai.explorer.eval.record;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.model.Message;
import net.geoprism.geoai.explorer.core.service.HarnessTraceListener.RoundTrace;
import net.geoprism.geoai.explorer.core.service.HarnessTraceListener.ToolCallTrace;
import net.geoprism.geoai.explorer.core.service.HarnessTraceListener.ToolExecutionTrace;
import net.geoprism.geoai.explorer.eval.record.Transcript.AttemptRecord;
import net.geoprism.geoai.explorer.eval.record.Transcript.TurnRecord;

/**
 * Replays the event sequence BedrockService emits for a turn that fails once
 * and succeeds on ChatService's retry.
 */
public class TraceRecorderTest
{
  @Test
  public void recordsEachAttemptRoundAndToolCall()
  {
    TraceRecorder recorder = new TraceRecorder();

    TurnRecord turn = new TurnRecord();
    recorder.beginTurn(turn);

    // Attempt 1: one tool round, then an empty final message.
    recorder.onInvocationStart("session", 1);
    recorder.onRound(new RoundTrace(0, "tool_use", "", 0, List.of(new ToolCallTrace("t1", "query", "{\"sparql\":\"SELECT\"}")), 100, 20, null, null, 5));
    recorder.onToolExecuted(new ToolExecutionTrace("t1", "query", "{\"sparql\":\"SELECT\"}", true, "SELECT", "[{\"a\":1},{\"a\":2}]", 3));
    recorder.onRound(new RoundTrace(1, "max_tokens", "", 0, List.of(), 150, 4000, null, null, 9));

    GenericRestException empty = new GenericRestException("AgentCore harness completed without returning a final assistant message (stop reason: max_tokens).");
    recorder.onInvocationEnd(null, empty);
    recorder.onPromptFailure(empty);

    // Attempt 2: answers directly.
    recorder.onInvocationStart("session", 1);
    recorder.onRound(new RoundTrace(0, "end_turn", "{\"text\":\"60 people\"}", 0, List.of(), 120, 30, null, null, 4));
    recorder.onInvocationEnd("{\"text\":\"60 people\"}", null);

    Message message = new Message();
    message.setContent("60 people");
    recorder.onPromptSuccess(message);

    assertTrue(turn == recorder.endTurn());

    assertEquals(2, turn.getAttempts().size());

    AttemptRecord first = turn.getAttempts().get(0);
    assertEquals(1, first.getNumber());
    assertEquals(2, first.getRounds().size());
    assertEquals("max_tokens", first.getRounds().get(1).getStopReason());
    assertEquals(1, first.getTools().size());
    assertEquals(2, first.getTools().get(0).getRowCount());
    assertEquals(250, first.getInputTokens());
    assertEquals(4020, first.getOutputTokens());
    assertNotNull(first.getError());
    assertNull(first.getContent());

    AttemptRecord second = turn.getAttempts().get(1);
    assertEquals(2, second.getNumber());
    assertEquals("60 people", second.getContent());
    assertEquals("{\"text\":\"60 people\"}", second.getFinalText());
    assertNull(second.getError());

    assertEquals(370, turn.inputTokens());
  }

  @Test
  public void failureBeforeInvocationIsStillAnAttempt()
  {
    TraceRecorder recorder = new TraceRecorder();

    TurnRecord turn = new TurnRecord();
    recorder.beginTurn(turn);
    recorder.onPromptFailure(new GenericRestException("The Bedrock AgentCore harness ARN must be configured before invocation."));
    recorder.endTurn();

    assertEquals(1, turn.getAttempts().size());
    assertNotNull(turn.getAttempts().get(0).getError());
  }

  @Test
  public void eventsOutsideATurnAreIgnored()
  {
    TraceRecorder recorder = new TraceRecorder();

    recorder.onInvocationStart("session", 1);
    recorder.onRound(new RoundTrace(0, "end_turn", "x", 0, List.of(), null, null, null, null, 1));
    recorder.onPromptSuccess(new Message());

    TurnRecord turn = new TurnRecord();
    recorder.beginTurn(turn);
    assertEquals(0, recorder.endTurn().getAttempts().size());
  }

  @Test
  public void longResultsAreTruncated()
  {
    TraceRecorder recorder = new TraceRecorder();

    TurnRecord turn = new TurnRecord();
    recorder.beginTurn(turn);
    recorder.onInvocationStart("session", 1);
    recorder.onToolExecuted(new ToolExecutionTrace("t1", "query", "{}", true, "SELECT", "x".repeat(TraceRecorder.MAX_RESULT_CHARS + 10), 1));
    recorder.endTurn();

    assertTrue(turn.getAttempts().get(0).getTools().get(0).isResultTruncated());
    assertEquals(TraceRecorder.MAX_RESULT_CHARS, turn.getAttempts().get(0).getTools().get(0).getResultText().length());
  }
}
