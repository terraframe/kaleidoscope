package net.geoprism.geoai.explorer.core.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import net.geoprism.geoai.explorer.core.config.TestConfiguration;
import net.geoprism.geoai.explorer.core.entity.Conversation;
import net.geoprism.geoai.explorer.core.model.ConversationType;

/**
 * Runs against the in-memory H2 database. Each test is transactional and rolls
 * back on completion, so tests do not see each other's data.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestConfiguration.class)
@Transactional
public class ConversationRepositoryIntegrationTest
{
  @Autowired
  private ConversationRepository repository;

  @Autowired
  private EntityManager          entityManager;

  private Conversation newConversation(String username, String sessionId)
  {
    return Conversation.builder() //
        .username(username) //
        .sessionId(sessionId) //
        .title("Title") //
        .type(ConversationType.EXPLORATION) //
        .build();
  }

  /**
   * Writes pending changes and empties the persistence context, so the next
   * read comes from the database rather than the cached entity.
   */
  private void flushAndClear()
  {
    entityManager.flush();
    entityManager.clear();
  }

  /**
   * Sets the creation date directly in the database, since the entity does not
   * allow it to be changed.
   */
  private void setCreatedDate(Conversation conversation, Instant createdDate)
  {
    entityManager.createNativeQuery("UPDATE conversation SET created_date = :createdDate WHERE id = :id") //
        .setParameter("createdDate", createdDate) //
        .setParameter("id", conversation.getId()) //
        .executeUpdate();
  }

  @Test
  public void testSave_PersistsAllFields()
  {
    Conversation conversation = newConversation("alice", "s1");
    conversation.setTitle("Levees");
    conversation.setType(ConversationType.REPORT);

    Long id = repository.save(conversation).getId();

    assertNotNull(id);

    flushAndClear();

    Conversation result = repository.findById(id).orElseThrow();

    assertEquals("alice", result.getUsername());
    assertEquals("s1", result.getSessionId());
    assertEquals("Levees", result.getTitle());
    assertEquals(ConversationType.REPORT, result.getType());
  }

  @Test
  public void testFindById_NotFound()
  {
    assertFalse(repository.findById(-1L).isPresent());
  }

  @Test
  public void testUpdate()
  {
    Conversation saved = repository.save(newConversation("alice", "s1"));

    saved.setTitle("Renamed");
    repository.save(saved);

    flushAndClear();

    assertEquals("Renamed", repository.findById(saved.getId()).orElseThrow().getTitle());
  }

  @Test
  public void testDelete()
  {
    Conversation saved = repository.save(newConversation("alice", "s1"));
    Conversation other = repository.save(newConversation("alice", "s2"));

    repository.delete(saved);

    flushAndClear();

    assertFalse(repository.existsById(saved.getId()));
    assertTrue(repository.existsById(other.getId()));
  }

  @Test
  public void testFindByUsernameAndSessionId()
  {
    Conversation alice1 = repository.save(newConversation("alice", "s1"));
    Conversation alice2 = repository.save(newConversation("alice", "s2"));
    Conversation bob1 = repository.save(newConversation("bob", "s1"));

    assertEquals(alice1.getId(), repository.findByUsernameAndSessionId("alice", "s1").orElseThrow().getId());
    assertEquals(alice2.getId(), repository.findByUsernameAndSessionId("alice", "s2").orElseThrow().getId());
    assertEquals(bob1.getId(), repository.findByUsernameAndSessionId("bob", "s1").orElseThrow().getId());
  }

  @Test
  public void testFindByUsernameAndSessionId_NotFound()
  {
    repository.save(newConversation("alice", "s1"));
    repository.save(newConversation("bob", "s2"));

    // Both values exist, but not on the same conversation
    assertFalse(repository.findByUsernameAndSessionId("alice", "s2").isPresent());
  }

  @Test
  public void testFindAllByUsernameOrderByCreatedDateDesc()
  {
    Conversation middle = repository.save(newConversation("alice", "middle"));
    Conversation newest = repository.save(newConversation("alice", "newest"));
    Conversation oldest = repository.save(newConversation("alice", "oldest"));
    repository.save(newConversation("bob", "other"));

    // A different order than they were saved in
    setCreatedDate(oldest, Instant.parse("2025-01-01T00:00:00Z"));
    setCreatedDate(middle, Instant.parse("2025-01-02T00:00:00Z"));
    setCreatedDate(newest, Instant.parse("2025-01-03T00:00:00Z"));
    flushAndClear();

    List<String> sessionIds = repository.findAllByUsernameOrderByCreatedDateDesc("alice") //
        .stream() //
        .map(Conversation::getSessionId) //
        .toList();

    assertEquals(List.of("newest", "middle", "oldest"), sessionIds);
  }

  @Test
  public void testFindAllByUsernameOrderByCreatedDateDesc_NoConversations()
  {
    repository.save(newConversation("alice", "s1"));

    assertTrue(repository.findAllByUsernameOrderByCreatedDateDesc("bob").isEmpty());
  }

  @Test
  public void testSave_DuplicateUsernameAndSessionIdFails()
  {
    repository.save(newConversation("alice", "s1"));

    assertThrows(DataIntegrityViolationException.class, () -> repository.save(newConversation("alice", "s1")));
  }

  @Test
  public void testSave_NullUsernameFails()
  {
    assertThrows(DataIntegrityViolationException.class, () -> repository.save(newConversation(null, "s1")));
  }

  @Test
  public void testSave_NullSessionIdFails()
  {
    assertThrows(DataIntegrityViolationException.class, () -> repository.save(newConversation("alice", null)));
  }

  @Test
  public void testSave_NullTitleFails()
  {
    Conversation conversation = newConversation("alice", "s1");
    conversation.setTitle(null);

    assertThrows(DataIntegrityViolationException.class, () -> repository.save(conversation));
  }

  @Test
  public void testSave_NullTypeFails()
  {
    Conversation conversation = newConversation("alice", "s1");
    conversation.setType(null);

    assertThrows(DataIntegrityViolationException.class, () -> repository.save(conversation));
  }

  @Test
  public void testSave_SetsCreatedDate()
  {
    Instant before = Instant.now().minusSeconds(1);

    Conversation saved = repository.save(newConversation("alice", "s1"));

    flushAndClear();

    Instant createdDate = repository.findById(saved.getId()).orElseThrow().getCreatedDate();
    Instant after = Instant.now().plusSeconds(1);

    assertNotNull(createdDate);
    assertTrue(createdDate.isAfter(before), "createdDate " + createdDate + " should be after " + before);
    assertTrue(createdDate.isBefore(after), "createdDate " + createdDate + " should be before " + after);
  }

  @Test
  public void testUpdate_DoesNotChangeCreatedDate()
  {
    Conversation saved = repository.save(newConversation("alice", "s1"));

    flushAndClear();

    Conversation conversation = repository.findById(saved.getId()).orElseThrow();
    Instant original = conversation.getCreatedDate();

    // Change a regular field and try to overwrite the creation timestamp
    conversation.setTitle("Renamed");
    conversation.setCreatedDate(Instant.EPOCH);
    repository.save(conversation);

    flushAndClear();

    Conversation reloaded = repository.findById(saved.getId()).orElseThrow();

    assertEquals("Renamed", reloaded.getTitle());
    assertEquals(original, reloaded.getCreatedDate());
  }
}
