package net.geoprism.geoai.explorer.web.controller;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.security.Principal;
import java.util.List;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import net.geoprism.geoai.explorer.core.model.AssistantRequest;
import net.geoprism.geoai.explorer.core.model.ConversationType;
import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.model.Message;
import net.geoprism.geoai.explorer.core.model.PromptRequest;
import net.geoprism.geoai.explorer.core.service.AsyncJobService;
import net.geoprism.geoai.explorer.core.service.ChatService;
import net.geoprism.geoai.explorer.core.service.ConversationService;

/**
 * Tests that {@link ChatController} saves each turn for the user who sent it.
 */
@ExtendWith(MockitoExtension.class)
public class ChatControllerTest
{
  private static final Principal      ALICE   = () -> "alice";

  @Mock
  private ChatService                 service;

  @Mock
  private AsyncJobService             jobs;

  @Mock
  private ConversationService         conversations;

  @InjectMocks
  private ChatController              controller;

  @Captor
  private ArgumentCaptor<Supplier<?>> job;

  private final PromptRequest         request = new PromptRequest("s1", "hello", List.of());

  private final Message               answer  = new Message();

  private Object runSubmittedJob()
  {
    verify(jobs).submit(job.capture());

    return job.getValue().get();
  }

  @Test
  public void testPrompt_RecordsTurn()
  {
    when(service.prompt("s1", List.of(), "hello")).thenReturn(answer);

    assertSame(answer, controller.prompt(request, ALICE).getBody());

    verify(conversations).recordTurn("alice", "s1", ConversationType.EXPLORATION, "hello", answer);
  }

  @Test
  public void testStartPrompt_RecordsTurnWhenJobRuns()
  {
    when(jobs.submit(any())).thenReturn("job-1");
    when(service.prompt("s1", List.of(), "hello")).thenReturn(answer);

    controller.startPrompt(request, ALICE);
    verifyNoInteractions(conversations);

    assertSame(answer, runSubmittedJob());

    verify(conversations).recordTurn("alice", "s1", ConversationType.EXPLORATION, "hello", answer);
  }

  @Test
  public void testStartAssistant_RecordsTurnWhenJobRuns()
  {
    AssistantRequest assistant = new AssistantRequest();
    assistant.setSessionId("s2");
    assistant.setPrompt("write a report");

    when(jobs.submit(any())).thenReturn("job-1");
    when(service.assistant("s2", List.of(), "write a report", null, null)).thenReturn(answer);

    controller.startAssistant(assistant, ALICE);

    assertSame(answer, runSubmittedJob());

    verify(conversations).recordTurn("alice", "s2", ConversationType.REPORT, "write a report", answer);
  }

  @Test
  public void testPrompt_WithoutLoginRecordsAnonymous()
  {
    when(service.prompt("s1", List.of(), "hello")).thenReturn(answer);

    controller.prompt(request, null);

    verify(conversations).recordTurn(ChatController.ANONYMOUS_USER, "s1", ConversationType.EXPLORATION, "hello", answer);
  }

  @Test
  public void testPrompt_ReturnsAnswerWhenSavingFails()
  {
    when(service.prompt("s1", List.of(), "hello")).thenReturn(answer);
    doThrow(new RuntimeException("database is down")).when(conversations).recordTurn("alice", "s1", ConversationType.EXPLORATION, "hello", answer);

    assertSame(answer, controller.prompt(request, ALICE).getBody());
  }

  @Test
  public void testPrompt_FailedPromptIsNotRecorded()
  {
    when(service.prompt("s1", List.of(), "hello")).thenThrow(new GenericRestException("failed"));

    assertThrows(GenericRestException.class, () -> controller.prompt(request, ALICE));

    verifyNoInteractions(conversations);
  }
}
