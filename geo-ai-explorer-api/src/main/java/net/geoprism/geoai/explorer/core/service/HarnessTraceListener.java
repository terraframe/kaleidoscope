package net.geoprism.geoai.explorer.core.service;

import java.util.List;

import net.geoprism.geoai.explorer.core.model.Message;

/**
 * Optional observer of what happens inside an AgentCore harness invocation:
 * each model round, each inline tool call and the outcome of each prompt
 * attempt.
 *
 * Production registers no listener. The LLM evaluation suite registers one to
 * record full transcripts, including attempts that {@link ChatService}'s retry
 * policy would otherwise hide.
 *
 * Every method has an empty default, and {@link BedrockService} swallows any
 * exception a listener throws, so a listener can never change the behaviour
 * of a chat request.
 */
public interface HarnessTraceListener
{
  /**
   * One tool call the model asked for in a round.
   */
  record ToolCallTrace(String toolUseId, String name, String input)
  {
  }

  /**
   * One model round: a single streamed response from the harness.
   *
   * @param round
   *          zero-based round number within the invocation
   * @param stopReason
   *          the harness stop reason, e.g. end_turn, tool_use, max_tokens
   * @param text
   *          the text the model streamed in this round
   * @param reasoningChars
   *          characters of reasoning content the model streamed in this round
   * @param toolCalls
   *          tool calls requested in this round
   * @param inputTokens
   *          input tokens reported by the harness, or null when not reported
   * @param outputTokens
   *          output tokens reported by the harness, or null when not reported
   * @param cacheReadTokens
   *          input tokens read from the prompt cache, or null when not
   *          reported
   * @param cacheWriteTokens
   *          input tokens written to the prompt cache, or null when not
   *          reported
   * @param millis
   *          wall-clock duration of the round
   */
  record RoundTrace(int round, String stopReason, String text, int reasoningChars, List<ToolCallTrace> toolCalls, Integer inputTokens, Integer outputTokens, Integer cacheReadTokens, Integer cacheWriteTokens, long millis)
  {
  }

  /**
   * One executed inline tool call.
   *
   * @param statement
   *          the SPARQL statement for the query tool, otherwise null
   * @param resultText
   *          the text returned to the model (with location handles in place of
   *          URIs when the response format uses them)
   */
  record ToolExecutionTrace(String toolUseId, String name, String input, boolean success, String statement, String resultText, long millis)
  {
  }

  /**
   * A harness invocation is starting.
   *
   * @param sessionId
   *          the harness session the invocation runs in
   * @param messageCount
   *          the number of conversation messages sent, history included
   */
  default void onInvocationStart(String sessionId, int messageCount)
  {
  }

  default void onRound(RoundTrace round)
  {
  }

  default void onToolExecuted(ToolExecutionTrace execution)
  {
  }

  /**
   * A harness invocation ended, with its final text or the error that ended
   * it.
   */
  default void onInvocationEnd(String finalText, Throwable error)
  {
  }

  /**
   * A chat prompt attempt produced a message.
   */
  default void onPromptSuccess(Message message)
  {
  }

  /**
   * A chat prompt attempt failed, including failures after the harness
   * returned, such as a final text that doesn't parse; or a report section
   * was rejected after the harness returned, for figures its facts don't
   * explain.
   */
  default void onPromptFailure(Throwable error)
  {
  }
}
