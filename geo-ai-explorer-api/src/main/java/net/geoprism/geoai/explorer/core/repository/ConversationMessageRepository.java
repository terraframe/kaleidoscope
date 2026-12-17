package net.geoprism.geoai.explorer.core.repository;

import java.util.List;

import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;

import net.geoprism.geoai.explorer.core.entity.Conversation;
import net.geoprism.geoai.explorer.core.entity.ConversationMessage;

@Repository
public interface ConversationMessageRepository extends CrudRepository<ConversationMessage, Long>
{
  /**
   * The messages of a conversation, oldest first.
   */
  List<ConversationMessage> findAllByConversationOrderById(Conversation conversation);

  void deleteAllByConversation(Conversation conversation);
}
