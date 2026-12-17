package net.geoprism.geoai.explorer.core.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.repository.CrudRepository;
import org.springframework.stereotype.Repository;

import net.geoprism.geoai.explorer.core.entity.Conversation;

@Repository
public interface ConversationRepository extends CrudRepository<Conversation, Long>
{
  Optional<Conversation> findByUsernameAndSessionId(String username, String sessionId);

  List<Conversation> findAllByUsernameOrderByCreatedDateDesc(String username);
}
