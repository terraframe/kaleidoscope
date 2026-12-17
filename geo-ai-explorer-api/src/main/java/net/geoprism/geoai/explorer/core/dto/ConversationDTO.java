package net.geoprism.geoai.explorer.core.dto;

import java.time.Instant;

import net.geoprism.geoai.explorer.core.entity.Conversation;
import net.geoprism.geoai.explorer.core.model.ConversationType;

/**
 * A conversation as listed to the user it belongs to, without its messages.
 */
public record ConversationDTO(String sessionId, String title, ConversationType type, Instant createdDate)
{
  public static ConversationDTO from(Conversation conversation)
  {
    return new ConversationDTO(conversation.getSessionId(), conversation.getTitle(), conversation.getType(), conversation.getCreatedDate());
  }
}
