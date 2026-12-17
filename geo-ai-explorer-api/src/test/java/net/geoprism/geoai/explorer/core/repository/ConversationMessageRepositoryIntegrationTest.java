package net.geoprism.geoai.explorer.core.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import net.geoprism.geoai.explorer.core.config.TestConfiguration;
import net.geoprism.geoai.explorer.core.entity.Conversation;
import net.geoprism.geoai.explorer.core.entity.ConversationMessage;
import net.geoprism.geoai.explorer.core.model.ConversationType;
import net.geoprism.geoai.explorer.core.model.HistoryMessageType;

/**
 * Runs against the in-memory H2 database. Each test is transactional and rolls
 * back on completion, so tests do not see each other's data.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestConfiguration.class)
@Transactional
public class ConversationMessageRepositoryIntegrationTest
{
  @Autowired
  private ConversationMessageRepository repository;

  @Autowired
  private ConversationRepository        conversationRepository;

  @Autowired
  private EntityManager                 entityManager;

  private Conversation                  conversation;

  private Conversation                  other;

  @BeforeEach
  public void setUp()
  {
    this.conversation = conversationRepository.save(newConversation("s1"));
    this.other = conversationRepository.save(newConversation("s2"));
  }

  private Conversation newConversation(String sessionId)
  {
    return Conversation.builder() //
        .username("alice") //
        .sessionId(sessionId) //
        .title("Title") //
        .type(ConversationType.EXPLORATION) //
        .build();
  }

  private ConversationMessage newMessage(Conversation conversation, String content)
  {
    return ConversationMessage.builder() //
        .conversation(conversation) //
        .type(HistoryMessageType.USER) //
        .content(content) //
        .build();
  }

  private List<String> contentsOf(Conversation conversation)
  {
    return repository.findAllByConversationOrderById(conversation) //
        .stream() //
        .map(ConversationMessage::getContent) //
        .toList();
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

  @Test
  public void testSave_PersistsAllFields()
  {
    // Longer than a default varchar column
    String content = "x".repeat(20_000);
    String response = "y".repeat(20_000);

    ConversationMessage message = newMessage(conversation, content);
    message.setType(HistoryMessageType.AI);
    message.setResponse(response);

    Long id = repository.save(message).getId();

    assertNotNull(id);

    flushAndClear();

    ConversationMessage result = repository.findById(id).orElseThrow();

    assertEquals(conversation.getId(), result.getConversation().getId());
    assertEquals(HistoryMessageType.AI, result.getType());
    assertEquals(content, result.getContent());
    assertEquals(response, result.getResponse());
  }

  @Test
  public void testSave_ResponseIsOptional()
  {
    ConversationMessage saved = repository.save(newMessage(conversation, "first"));

    flushAndClear();

    assertNull(repository.findById(saved.getId()).orElseThrow().getResponse());
  }

  @Test
  public void testFindById_NotFound()
  {
    assertFalse(repository.findById(-1L).isPresent());
  }

  @Test
  public void testFindAllByConversationOrderById()
  {
    ConversationMessage first = repository.save(newMessage(conversation, "first"));
    repository.save(newMessage(other, "other"));
    repository.save(newMessage(conversation, "second"));
    repository.save(newMessage(conversation, "third"));

    // The order must not depend on the creation dates, which can be equal
    entityManager.createNativeQuery("UPDATE conversation_message SET created_date = :createdDate WHERE id = :id") //
        .setParameter("createdDate", Instant.now().plusSeconds(3600)) //
        .setParameter("id", first.getId()) //
        .executeUpdate();
    flushAndClear();

    assertEquals(List.of("first", "second", "third"), contentsOf(conversation));
    assertEquals(List.of("other"), contentsOf(other));
  }

  @Test
  public void testFindAllByConversationOrderById_NoMessages()
  {
    repository.save(newMessage(other, "other"));

    assertTrue(repository.findAllByConversationOrderById(conversation).isEmpty());
  }

  @Test
  public void testDeleteAllByConversation()
  {
    repository.save(newMessage(conversation, "first"));
    repository.save(newMessage(conversation, "second"));
    repository.save(newMessage(other, "other"));

    repository.deleteAllByConversation(conversation);

    flushAndClear();

    assertTrue(contentsOf(conversation).isEmpty());
    assertEquals(List.of("other"), contentsOf(other));
    assertTrue(conversationRepository.existsById(conversation.getId()), "Deleting messages must not delete their conversation");
  }

  @Test
  public void testDeleteAllByConversation_NoMessages()
  {
    repository.save(newMessage(other, "other"));

    repository.deleteAllByConversation(conversation);

    flushAndClear();

    assertEquals(List.of("other"), contentsOf(other));
  }

  @Test
  public void testDeleteConversation_WithMessagesFails()
  {
    repository.save(newMessage(conversation, "first"));

    flushAndClear();

    conversationRepository.deleteById(conversation.getId());

    // The query flushes the pending delete
    assertThrows(DataIntegrityViolationException.class, () -> conversationRepository.count());
  }

  @Test
  public void testSave_NullConversationFails()
  {
    assertThrows(DataIntegrityViolationException.class, () -> repository.save(newMessage(null, "first")));
  }

  @Test
  public void testSave_NullTypeFails()
  {
    ConversationMessage message = newMessage(conversation, "first");
    message.setType(null);

    assertThrows(DataIntegrityViolationException.class, () -> repository.save(message));
  }

  @Test
  public void testSave_NullContentFails()
  {
    assertThrows(DataIntegrityViolationException.class, () -> repository.save(newMessage(conversation, null)));
  }

  @Test
  public void testSave_SetsCreatedDate()
  {
    Instant before = Instant.now().minusSeconds(1);

    ConversationMessage saved = repository.save(newMessage(conversation, "first"));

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
    ConversationMessage saved = repository.save(newMessage(conversation, "first"));

    flushAndClear();

    ConversationMessage message = repository.findById(saved.getId()).orElseThrow();
    Instant original = message.getCreatedDate();

    // Change a regular field and try to overwrite the creation timestamp
    message.setContent("changed");
    message.setCreatedDate(Instant.EPOCH);
    repository.save(message);

    flushAndClear();

    ConversationMessage reloaded = repository.findById(saved.getId()).orElseThrow();

    assertEquals("changed", reloaded.getContent());
    assertEquals(original, reloaded.getCreatedDate());
  }
}
