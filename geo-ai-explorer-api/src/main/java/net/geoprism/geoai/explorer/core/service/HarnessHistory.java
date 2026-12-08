/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

import net.geoprism.geoai.explorer.core.model.HistoryMessage;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessContentBlock;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessConversationRole;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessMessage;

/**
 * Builds the message list sent to the chat agent harness on every turn.
 *
 * AgentCore Memory is disabled in the deployed environment, so a harness
 * session only remembers earlier turns while its VM stays warm (about 15
 * idle minutes). Rather than rely on that, every turn runs in a fresh
 * harness session and is given the conversation so far, as plain text, from
 * the copy the browser keeps. Tool calls and tool results from earlier turns
 * are not carried over; the replies themselves (which include the location
 * links and codes the user would refer back to) are.
 *
 * The list must start with a user message and alternate user/assistant, as
 * the model requires. The browser's copy doesn't guarantee that (a turn
 * whose reply failed leaves two user messages in a row), so consecutive
 * messages from the same side are merged.
 */
public final class HarnessHistory
{
  /**
   * Most earlier messages (user + assistant) sent with a turn: 20 exchanges.
   * The UI suggests starting a new conversation at the same point (see
   * AichatComponent.MAX_MESSAGES_PER_CONVERSATION).
   */
  public static final int MAX_MESSAGES = 40;

  /**
   * Most characters of earlier messages sent with a turn. Keeps a long
   * conversation (or a few very long replies) from overflowing the model's
   * context window or making each turn needlessly expensive.
   */
  public static final int MAX_CHARS    = 40_000;

  private HarnessHistory()
  {
  }

  private static final class Turn
  {
    private final HarnessConversationRole role;

    private final StringBuilder           text;

    private String                        last;

    private Turn(HarnessConversationRole role, String text)
    {
      this.role = role;
      this.text = new StringBuilder(text);
      this.last = text;
    }

    private void append(String text)
    {
      // A user who resends the same question after a failed reply shouldn't
      // have it repeated back to the model.
      if (!text.equals(this.last))
      {
        this.text.append("\n\n").append(text);
        this.last = text;
      }
    }
  }

  public static List<HarnessMessage> toHarnessMessages(List<HistoryMessage> history, String prompt)
  {
    List<Turn> turns = merge(history);

    // Keep the newest turns that fit within the limits.
    LinkedList<Turn> kept = new LinkedList<>();
    int chars = 0;

    for (int i = turns.size() - 1; i >= 0 && kept.size() < MAX_MESSAGES; i--)
    {
      Turn turn = turns.get(i);
      int length = turn.text.length();

      if (chars + length > MAX_CHARS)
      {
        break;
      }

      chars += length;
      kept.addFirst(turn);
    }

    // The list must start with a user message.
    while (!kept.isEmpty() && kept.getFirst().role != HarnessConversationRole.USER)
    {
      kept.removeFirst();
    }

    // The new prompt is the final user message. If the history ends with a
    // user message that never got a reply, fold it into the prompt.
    String text = prompt == null ? "" : prompt.trim();

    if (!kept.isEmpty() && kept.getLast().role == HarnessConversationRole.USER)
    {
      Turn unanswered = kept.removeLast();
      unanswered.append(text);
      text = unanswered.text.toString();
    }

    List<HarnessMessage> messages = new ArrayList<>(kept.size() + 1);

    for (Turn turn : kept)
    {
      messages.add(message(turn.role, turn.text.toString()));
    }

    messages.add(message(HarnessConversationRole.USER, text));

    return messages;
  }

  private static List<Turn> merge(List<HistoryMessage> history)
  {
    List<Turn> turns = new ArrayList<>();

    if (history == null)
    {
      return turns;
    }

    for (HistoryMessage message : history)
    {
      if (message == null || message.getType() == null || message.getContent() == null)
      {
        continue;
      }

      String content = message.getContent().trim();

      if (content.isEmpty())
      {
        continue;
      }

      HarnessConversationRole role = switch (message.getType())
      {
        case USER -> HarnessConversationRole.USER;
        case AI -> HarnessConversationRole.ASSISTANT;
      };

      Turn previous = turns.isEmpty() ? null : turns.get(turns.size() - 1);

      if (previous != null && previous.role == role)
      {
        previous.append(content);
      }
      else
      {
        turns.add(new Turn(role, content));
      }
    }

    return turns;
  }

  private static HarnessMessage message(HarnessConversationRole role, String text)
  {
    return HarnessMessage.builder() //
        .role(role) //
        .content(HarnessContentBlock.builder().text(text).build()) //
        .build();
  }
}
