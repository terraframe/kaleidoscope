package net.geoprism.geoai.explorer.core.dto;

import java.time.Instant;

import net.geoprism.geoai.explorer.core.entity.Conversation;
import net.geoprism.geoai.explorer.core.model.ConversationType;
import net.geoprism.geoai.explorer.core.model.ReportSelection;
import tools.jackson.databind.json.JsonMapper;

/**
 * A conversation as listed to the user it belongs to, without its messages.
 * The report selection is null until the user saves one.
 */
public record ConversationDTO(String sessionId, String title, ConversationType type, Instant createdDate, ReportSelection reportSelection)
{
  public static ConversationDTO from(Conversation conversation)
  {
    String json = conversation.getReportSelection();
    ReportSelection selection = json != null ? JsonMapper.shared().readValue(json, ReportSelection.class) : null;

    return new ConversationDTO(conversation.getSessionId(), conversation.getTitle(), conversation.getType(), conversation.getCreatedDate(), selection);
  }
}
