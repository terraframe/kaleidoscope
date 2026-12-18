/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import net.geoprism.geoai.explorer.core.entity.Conversation;
import net.geoprism.geoai.explorer.core.entity.ConversationMessage;
import net.geoprism.geoai.explorer.core.model.ConversationType;
import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.model.HistoryMessageType;
import net.geoprism.geoai.explorer.core.model.Message;
import net.geoprism.geoai.explorer.core.model.ReportSelection;
import net.geoprism.geoai.explorer.core.repository.ConversationMessageRepository;
import net.geoprism.geoai.explorer.core.repository.ConversationRepository;
import tools.jackson.databind.json.JsonMapper;

/**
 * Saves users' conversations in the database.
 */
@Service
public class ConversationService
{
  /*
   * Where a title taken from the user's first message is cut off. Matches
   * updateConversationTitle() in the UI's aichat.component.ts.
   */
  private static final int                    MAX_TITLE_LENGTH = 28;

  private final ConversationRepository        conversations;

  private final ConversationMessageRepository messages;

  public ConversationService(ConversationRepository conversations, ConversationMessageRepository messages)
  {
    this.conversations = conversations;
    this.messages = messages;
  }

  /**
   * Adds a user's message and its answer to their conversation, creating the
   * conversation on its first turn, titled with the start of that message.
   */
  @Transactional
  public void recordTurn(String username, String sessionId, ConversationType type, String prompt, Message response)
  {
    Conversation conversation = this.conversations.findByUsernameAndSessionId(username, sessionId) //
        .orElseGet(() -> this.conversations.save(Conversation.builder() //
            .username(username) //
            .sessionId(sessionId) //
            .title(toTitle(prompt)) //
            .type(type) //
            .build()));

    this.messages.save(ConversationMessage.builder() //
        .conversation(conversation) //
        .type(HistoryMessageType.USER) //
        .content(prompt) //
        .build());

    this.messages.save(ConversationMessage.builder() //
        .conversation(conversation) //
        .type(HistoryMessageType.AI) //
        .content(response.getContent()) //
        .response(JsonMapper.shared().writeValueAsString(response)) //
        .build());
  }

  /**
   * The user's conversations, newest first, without their messages.
   */
  @Transactional(readOnly = true)
  public List<Conversation> list(String username)
  {
    return this.conversations.findAllByUsernameOrderByCreatedDateDesc(username);
  }

  /**
   * The messages of one of the user's conversations, oldest first. Fails with a
   * 404 if the user has no such conversation.
   */
  @Transactional(readOnly = true)
  public List<ConversationMessage> load(String username, String sessionId)
  {
    return this.messages.findAllByConversationOrderById(getOrThrow(username, sessionId));
  }

  /**
   * Changes the title of one of the user's conversations. Fails with a 404 if
   * the user has no such conversation.
   */
  @Transactional
  public Conversation rename(String username, String sessionId, String title)
  {
    Conversation conversation = getOrThrow(username, sessionId);
    conversation.setTitle(title.trim());

    return this.conversations.save(conversation);
  }

  /**
   * Saves the setup of one of the user's report conversations. A conversation
   * the user hasn't asked anything in yet isn't saved, so it is created here,
   * with the given title. Fails with a 400 for a conversation that isn't a
   * report.
   */
  @Transactional
  public Conversation saveReportSelection(String username, String sessionId, String title, ReportSelection selection)
  {
    Conversation conversation = this.conversations.findByUsernameAndSessionId(username, sessionId) //
        .orElseGet(() -> Conversation.builder() //
            .username(username) //
            .sessionId(sessionId) //
            .title(title.trim()) //
            .type(ConversationType.REPORT) //
            .build());

    if (conversation.getType() != ConversationType.REPORT)
    {
      GenericRestException exception = new GenericRestException("Only a report conversation has a report setup.");
      exception.setStatus(HttpStatus.BAD_REQUEST.value());

      throw exception;
    }

    conversation.setReportSelection(JsonMapper.shared().writeValueAsString(selection));

    return this.conversations.save(conversation);
  }

  /**
   * Deletes one of the user's conversations and its messages. Fails with a 404
   * if the user has no such conversation.
   */
  @Transactional
  public void delete(String username, String sessionId)
  {
    Conversation conversation = getOrThrow(username, sessionId);

    this.messages.deleteAllByConversation(conversation);
    this.conversations.delete(conversation);
  }

  private static String toTitle(String prompt)
  {
    String trimmed = prompt.trim();

    return trimmed.length() > MAX_TITLE_LENGTH ? trimmed.substring(0, MAX_TITLE_LENGTH) + "..." : trimmed;
  }

  private Conversation getOrThrow(String username, String sessionId)
  {
    return this.conversations.findByUsernameAndSessionId(username, sessionId).orElseThrow(() -> {
      GenericRestException exception = new GenericRestException("The requested conversation could not be found.");
      exception.setStatus(HttpStatus.NOT_FOUND.value());

      return exception;
    });
  }
}
