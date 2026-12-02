/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import net.geoprism.geoai.explorer.core.model.HistoryMessage;
import net.geoprism.geoai.explorer.core.model.HistoryMessageType;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessMessage;

public class HarnessHistoryTest
{
  private static HistoryMessage user(String text)
  {
    return new HistoryMessage(HistoryMessageType.USER, text);
  }

  private static HistoryMessage ai(String text)
  {
    return new HistoryMessage(HistoryMessageType.AI, text);
  }

  /**
   * Renders messages as "role:text" for compact assertions.
   */
  private static List<String> render(List<HarnessMessage> messages)
  {
    return messages.stream() //
        .map(m -> m.roleAsString().toLowerCase() + ":" + m.content().get(0).text()) //
        .collect(Collectors.toList());
  }

  @Test
  public void noHistorySendsOnlyThePrompt()
  {
    assertEquals(List.of("user:hello"), render(HarnessHistory.toHarnessMessages(null, "hello")));
    assertEquals(List.of("user:hello"), render(HarnessHistory.toHarnessMessages(List.of(), " hello ")));
  }

  @Test
  public void historyPrecedesThePrompt()
  {
    List<HistoryMessage> history = List.of(user("q1"), ai("a1"), user("q2"), ai("a2"));

    assertEquals(List.of("user:q1", "assistant:a1", "user:q2", "assistant:a2", "user:q3"), render(HarnessHistory.toHarnessMessages(history, "q3")));
  }

  @Test
  public void unansweredQuestionIsFoldedIntoThePrompt()
  {
    // A reply that failed is left out by the browser, so its question has no
    // answer.
    List<HistoryMessage> history = List.of(user("q1"), ai("a1"), user("q2"));

    assertEquals(List.of("user:q1", "assistant:a1", "user:q2\n\nq3"), render(HarnessHistory.toHarnessMessages(history, "q3")));
  }

  @Test
  public void resentQuestionIsNotRepeated()
  {
    List<HistoryMessage> history = List.of(user("q1"), ai("a1"), user("q2"));

    assertEquals(List.of("user:q1", "assistant:a1", "user:q2"), render(HarnessHistory.toHarnessMessages(history, "q2")));
  }

  @Test
  public void consecutiveMessagesFromOneSideAreMerged()
  {
    List<HistoryMessage> history = List.of(user("q1"), user("q2"), ai("a1"), ai("a2"));

    assertEquals(List.of("user:q1\n\nq2", "assistant:a1\n\na2", "user:q3"), render(HarnessHistory.toHarnessMessages(history, "q3")));
  }

  @Test
  public void blankAndMalformedMessagesAreSkipped()
  {
    List<HistoryMessage> history = Arrays.asList(null, user("  "), new HistoryMessage(null, "x"), user(null), user("q1"), ai(""), ai("a1"));

    assertEquals(List.of("user:q1", "assistant:a1", "user:q2"), render(HarnessHistory.toHarnessMessages(history, "q2")));
  }

  @Test
  public void historyStartsWithAUserMessage()
  {
    List<HistoryMessage> history = List.of(ai("intro"), user("q1"), ai("a1"));

    assertEquals(List.of("user:q1", "assistant:a1", "user:q2"), render(HarnessHistory.toHarnessMessages(history, "q2")));
  }

  @Test
  public void onlyTheNewestMessagesAreKept()
  {
    List<HistoryMessage> history = new ArrayList<>();

    int exchanges = HarnessHistory.MAX_MESSAGES / 2 + 10;

    for (int i = 0; i < exchanges; i++)
    {
      history.add(user("q" + i));
      history.add(ai("a" + i));
    }

    List<String> rendered = render(HarnessHistory.toHarnessMessages(history, "next"));

    assertEquals(HarnessHistory.MAX_MESSAGES + 1, rendered.size());
    assertEquals("user:q10", rendered.get(0));
    assertEquals("assistant:a" + (exchanges - 1), rendered.get(rendered.size() - 2));
    assertEquals("user:next", rendered.get(rendered.size() - 1));
  }

  @Test
  public void historyIsCappedByLength()
  {
    String big = "x".repeat(HarnessHistory.MAX_CHARS / 2);

    // q0/a0 don't fit once the two big messages are in; the oldest kept
    // message would then be an assistant reply, so it's dropped too.
    List<HistoryMessage> history = List.of(user("q0"), ai("a0"), user(big), ai(big), user("q2"), ai("a2"));

    assertEquals(List.of("user:q2", "assistant:a2", "user:q3"), render(HarnessHistory.toHarnessMessages(history, "q3")));
  }
}
