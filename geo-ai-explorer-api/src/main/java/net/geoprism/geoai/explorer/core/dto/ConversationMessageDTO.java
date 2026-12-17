package net.geoprism.geoai.explorer.core.dto;

import java.time.Instant;

import net.geoprism.geoai.explorer.core.entity.ConversationMessage;
import net.geoprism.geoai.explorer.core.model.HistoryMessageType;
import net.geoprism.geoai.explorer.core.model.Message;
import tools.jackson.databind.json.JsonMapper;

/**
 * One message of a conversation.
 *
 * @param response The whole answer, as it was first returned. Null for the
 *          user's messages.
 */
public record ConversationMessageDTO(HistoryMessageType type, String content, Message response, Instant createdDate)
{
  public static ConversationMessageDTO from(ConversationMessage message)
  {
    Message response = message.getResponse() != null ? JsonMapper.shared().readValue(message.getResponse(), Message.class) : null;

    return new ConversationMessageDTO(message.getType(), message.getContent(), response, message.getCreatedDate());
  }
}
