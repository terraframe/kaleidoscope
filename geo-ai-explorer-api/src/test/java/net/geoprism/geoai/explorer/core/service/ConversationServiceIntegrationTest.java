package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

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
import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.model.HistoryMessageType;
import net.geoprism.geoai.explorer.core.model.Message;
import net.geoprism.geoai.explorer.core.model.ReportSelection;
import net.geoprism.geoai.explorer.core.repository.ConversationMessageRepository;
import net.geoprism.geoai.explorer.core.repository.ConversationRepository;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs against the in-memory H2 database. Each test is transactional and rolls
 * back on completion, so tests do not see each other's data.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestConfiguration.class)
@Transactional
public class ConversationServiceIntegrationTest
{
  @Autowired
  private ConversationService           service;

  @Autowired
  private ConversationRepository        conversations;

  @Autowired
  private ConversationMessageRepository messages;

  @Autowired
  private EntityManager                 entityManager;

  private Message answer(String content)
  {
    Message message = new Message();
    message.setContent(content);
    message.setMapStatement("SELECT * WHERE { ?s ?p ?o }");

    return message;
  }

  private List<ConversationMessage> messagesOf(String username, String sessionId)
  {
    // Read from the database rather than the cached entities
    entityManager.flush();
    entityManager.clear();

    return messages.findAllByConversationOrderById(conversations.findByUsernameAndSessionId(username, sessionId).orElseThrow());
  }

  @Test
  public void testRecordTurn_SavesPromptAndAnswer()
  {
    // Longer than a default varchar column
    String prompt = "x".repeat(20_000);
    Message answer = answer("There are 3");

    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, prompt, answer);

    List<ConversationMessage> saved = messagesOf("alice", "s1");

    assertEquals(2, saved.size());
    assertEquals(HistoryMessageType.USER, saved.get(0).getType());
    assertEquals(prompt, saved.get(0).getContent());
    assertNull(saved.get(0).getResponse());
    assertEquals(HistoryMessageType.AI, saved.get(1).getType());
    assertEquals("There are 3", saved.get(1).getContent());
    assertEquals(answer, JsonMapper.shared().readValue(saved.get(1).getResponse(), Message.class));
  }

  @Test
  public void testRecordTurn_AppendsToExistingConversation()
  {
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "first", answer("one"));
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "second", answer("two"));

    assertEquals(List.of("first", "one", "second", "two"), messagesOf("alice", "s1").stream().map(ConversationMessage::getContent).toList());
    assertEquals(1, conversations.findAllByUsernameOrderByCreatedDateDesc("alice").size());
  }

  @Test
  public void testRecordTurn_SameSessionIdOfAnotherUserIsSeparate()
  {
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "from alice", answer("one"));
    service.recordTurn("bob", "s1", ConversationType.EXPLORATION, "from bob", answer("two"));

    assertEquals(List.of("from alice", "one"), messagesOf("alice", "s1").stream().map(ConversationMessage::getContent).toList());
    assertEquals(List.of("from bob", "two"), messagesOf("bob", "s1").stream().map(ConversationMessage::getContent).toList());
    assertNotEquals(conversations.findByUsernameAndSessionId("alice", "s1").orElseThrow().getId(), conversations.findByUsernameAndSessionId("bob", "s1").orElseThrow().getId());
  }

  @Test
  public void testDuplicateConversationFails()
  {
    conversations.save(Conversation.builder().username("alice").sessionId("s1").title("Title").type(ConversationType.EXPLORATION).build());

    assertThrows(DataIntegrityViolationException.class, () -> conversations.save(Conversation.builder().username("alice").sessionId("s1").title("Title").type(ConversationType.EXPLORATION).build()));
  }

  @Test
  public void testList_ReturnsOnlyTheUsersConversationsNewestFirst() throws InterruptedException
  {
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "first", answer("one"));
    Thread.sleep(5); // So the creation dates differ
    service.recordTurn("alice", "s2", ConversationType.EXPLORATION, "second", answer("two"));
    service.recordTurn("bob", "s3", ConversationType.EXPLORATION, "third", answer("three"));

    assertEquals(List.of("s2", "s1"), service.list("alice").stream().map(Conversation::getSessionId).toList());
    assertTrue(service.list("carol").isEmpty());
  }

  @Test
  public void testLoad_ReturnsMessagesOldestFirst()
  {
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "first", answer("one"));
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "second", answer("two"));

    assertEquals(List.of("first", "one", "second", "two"), service.load("alice", "s1").stream().map(ConversationMessage::getContent).toList());
  }

  @Test
  public void testLoad_AnotherUsersConversationIsNotFound()
  {
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "first", answer("one"));

    assertEquals(404, assertThrows(GenericRestException.class, () -> service.load("bob", "s1")).getStatus());
  }

  @Test
  public void testDelete_RemovesOnlyThatConversationAndItsMessages()
  {
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "first", answer("one"));
    service.recordTurn("alice", "s2", ConversationType.EXPLORATION, "second", answer("two"));
    service.recordTurn("bob", "s1", ConversationType.EXPLORATION, "third", answer("three"));

    long before = messages.count();

    service.delete("alice", "s1");
    entityManager.flush();
    entityManager.clear();

    assertEquals(before - 2, messages.count());
    assertEquals(List.of("s2"), service.list("alice").stream().map(Conversation::getSessionId).toList());
    assertEquals(2, service.load("alice", "s2").size());
    assertEquals(2, service.load("bob", "s1").size());
  }

  @Test
  public void testDelete_AnotherUsersConversationIsNotFound()
  {
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "first", answer("one"));

    assertEquals(404, assertThrows(GenericRestException.class, () -> service.delete("bob", "s1")).getStatus());
    assertEquals(2, service.load("alice", "s1").size());
  }

  @Test
  public void testRecordTurn_SetsTitleAndTypeFromFirstTurn()
  {
    service.recordTurn("alice", "s1", ConversationType.REPORT, "  Write a report  ", answer("one"));
    service.recordTurn("alice", "s1", ConversationType.REPORT, "Make it shorter", answer("two"));
    entityManager.flush();
    entityManager.clear();

    Conversation conversation = service.list("alice").get(0);

    assertEquals("Write a report", conversation.getTitle());
    assertEquals(ConversationType.REPORT, conversation.getType());
  }

  @Test
  public void testRecordTurn_ShortensLongTitle()
  {
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "a".repeat(28), answer("one"));
    service.recordTurn("alice", "s2", ConversationType.EXPLORATION, "a".repeat(29), answer("two"));

    assertEquals("a".repeat(28), conversations.findByUsernameAndSessionId("alice", "s1").orElseThrow().getTitle());
    assertEquals("a".repeat(28) + "...", conversations.findByUsernameAndSessionId("alice", "s2").orElseThrow().getTitle());
  }

  @Test
  public void testRename_KeepsTitleOnLaterTurns()
  {
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "first", answer("one"));
    service.rename("alice", "s1", " Levees ");
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "second", answer("two"));
    entityManager.flush();
    entityManager.clear();

    assertEquals("Levees", service.list("alice").get(0).getTitle());
  }

  @Test
  public void testRename_AnotherUsersConversationIsNotFound()
  {
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "first", answer("one"));

    assertEquals(404, assertThrows(GenericRestException.class, () -> service.rename("bob", "s1", "Mine")).getStatus());
    assertEquals("first", service.list("alice").get(0).getTitle());
  }

  private ReportSelection selection()
  {
    return ReportSelection.builder() //
        .templateId("flood") //
        .projectId(7L) //
        .factIds(List.of(1L, 2L)) //
        .sectionFacts(Map.of("Summary", List.of(2L))) //
        .sectionNotes(Map.of("Summary", "x".repeat(20_000))) //
        .build();
  }

  private ReportSelection savedSelection(String username, String sessionId)
  {
    entityManager.flush();
    entityManager.clear();

    String json = conversations.findByUsernameAndSessionId(username, sessionId).orElseThrow().getReportSelection();

    return JsonMapper.shared().readValue(json, ReportSelection.class);
  }

  @Test
  public void testSaveReportSelection_CreatesConversationNotAskedYet()
  {
    service.saveReportSelection("alice", "s1", " New report ", selection());

    Conversation saved = service.list("alice").get(0);

    assertEquals("New report", saved.getTitle());
    assertEquals(ConversationType.REPORT, saved.getType());
    assertEquals(selection(), savedSelection("alice", "s1"));
    assertTrue(messagesOf("alice", "s1").isEmpty());
  }

  @Test
  public void testSaveReportSelection_ReplacesSetupAndKeepsTitle()
  {
    service.recordTurn("alice", "s1", ConversationType.REPORT, "Write a report", answer("one"));
    service.saveReportSelection("alice", "s1", "Ignored", selection());
    service.saveReportSelection("alice", "s1", "Ignored", ReportSelection.builder().build());

    assertEquals("Write a report", service.list("alice").get(0).getTitle());
    assertEquals(ReportSelection.builder().build(), savedSelection("alice", "s1"));
  }

  @Test
  public void testSaveReportSelection_KeptOnLaterTurns()
  {
    service.saveReportSelection("alice", "s1", "New report", selection());
    service.recordTurn("alice", "s1", ConversationType.REPORT, "Write a report", answer("one"));

    assertEquals("New report", service.list("alice").get(0).getTitle());
    assertEquals(selection(), savedSelection("alice", "s1"));
    assertEquals(2, messagesOf("alice", "s1").size());
  }

  @Test
  public void testSaveReportSelection_RejectsExplorationConversation()
  {
    service.recordTurn("alice", "s1", ConversationType.EXPLORATION, "first", answer("one"));

    assertEquals(400, assertThrows(GenericRestException.class, () -> service.saveReportSelection("alice", "s1", "Mine", selection())).getStatus());
    assertNull(conversations.findByUsernameAndSessionId("alice", "s1").orElseThrow().getReportSelection());
  }

  @Test
  public void testSaveReportSelection_DoesNotTouchAnotherUsersConversation()
  {
    service.recordTurn("alice", "s1", ConversationType.REPORT, "first", answer("one"));
    service.saveReportSelection("bob", "s1", "Mine", selection());

    assertNull(conversations.findByUsernameAndSessionId("alice", "s1").orElseThrow().getReportSelection());
    assertEquals(selection(), savedSelection("bob", "s1"));
  }
}
