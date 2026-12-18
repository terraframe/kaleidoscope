package net.geoprism.geoai.explorer.web.controller;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import net.geoprism.geoai.explorer.core.entity.Conversation;
import net.geoprism.geoai.explorer.core.entity.ConversationMessage;
import net.geoprism.geoai.explorer.core.model.ConversationType;
import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.model.HistoryMessageType;
import net.geoprism.geoai.explorer.core.model.ReportSelection;
import net.geoprism.geoai.explorer.core.service.AsyncJobService;
import net.geoprism.geoai.explorer.core.service.ChatService;
import net.geoprism.geoai.explorer.core.service.ConversationService;

/**
 * Web-layer tests for the conversation endpoints of {@link ChatController}.
 * Request mapping, JSON conversion and validation are real; the services are
 * mocked and no security filters are loaded.
 */
@ExtendWith(MockitoExtension.class)
public class ChatControllerConversationsTest
{
  private static final String    BASE_URL     = "/api/chat/conversations";

  private static final Principal ALICE        = () -> "alice";

  @Mock
  private ChatService            service;

  @Mock
  private AsyncJobService        jobs;

  @Mock
  private ConversationService    conversations;

  @InjectMocks
  private ChatController         controller;

  private MockMvc                mockMvc;

  private final Conversation     conversation = Conversation.builder() //
      .id(1L) //
      .username("alice") //
      .sessionId("s1") //
      .title("Levees") //
      .type(ConversationType.REPORT) //
      .createdDate(Instant.parse("2026-01-02T03:04:05Z")) //
      .build();

  @BeforeEach
  public void setUp()
  {
    this.mockMvc = MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(new ExceptionHandlerAdvice()).build();
  }

  private GenericRestException notFound()
  {
    GenericRestException exception = new GenericRestException("not found");
    exception.setStatus(404);

    return exception;
  }

  @Test
  public void testList() throws Exception
  {
    when(conversations.list("alice")).thenReturn(List.of(conversation));

    mockMvc.perform(get(BASE_URL).principal(ALICE)) //
        .andExpect(status().isOk()) //
        .andExpect(jsonPath("$.length()").value(1)) //
        .andExpect(jsonPath("$[0].sessionId").value("s1")) //
        .andExpect(jsonPath("$[0].title").value("Levees")) //
        .andExpect(jsonPath("$[0].type").value("REPORT")) //
        .andExpect(jsonPath("$[0].createdDate").value("2026-01-02T03:04:05Z")) //
        .andExpect(jsonPath("$[0].reportSelection").isEmpty());
  }

  @Test
  public void testList_IncludesSavedReportSelection() throws Exception
  {
    conversation.setReportSelection("{\"templateId\":\"flood\",\"projectId\":7,\"factIds\":[1],\"sectionFacts\":{\"Summary\":[1]},\"sectionNotes\":{\"Summary\":\"Short\"}}");
    when(conversations.list("alice")).thenReturn(List.of(conversation));

    mockMvc.perform(get(BASE_URL).principal(ALICE)) //
        .andExpect(status().isOk()) //
        .andExpect(jsonPath("$[0].reportSelection.templateId").value("flood")) //
        .andExpect(jsonPath("$[0].reportSelection.projectId").value(7)) //
        .andExpect(jsonPath("$[0].reportSelection.sectionFacts.Summary[0]").value(1)) //
        .andExpect(jsonPath("$[0].reportSelection.sectionNotes.Summary").value("Short"));
  }

  @Test
  public void testSaveReportSelection() throws Exception
  {
    ReportSelection expected = ReportSelection.builder() //
        .projectId(7L) //
        .factIds(List.of(1L)) //
        .sectionFacts(Map.of()) //
        .sectionNotes(Map.of()) //
        .build();

    when(conversations.saveReportSelection(eq("alice"), eq("s1"), eq("New report"), eq(expected))).thenReturn(conversation);

    // Saved without a template: an unfinished setup can be saved
    String body = "{\"title\":\"New report\",\"reportSelection\":{\"templateId\":null,\"projectId\":7,\"factIds\":[1],\"sectionFacts\":{},\"sectionNotes\":{}}}";

    mockMvc.perform(put(BASE_URL + "/s1/report-selection").principal(ALICE).contentType(MediaType.APPLICATION_JSON).content(body)) //
        .andExpect(status().isOk()) //
        .andExpect(jsonPath("$.sessionId").value("s1"));
  }

  @Test
  public void testSaveReportSelection_RejectsMissingSelectionOrTitle() throws Exception
  {
    for (String body : List.of("{\"title\":\"New report\"}", "{\"title\":\" \",\"reportSelection\":{}}"))
    {
      mockMvc.perform(put(BASE_URL + "/s1/report-selection").principal(ALICE).contentType(MediaType.APPLICATION_JSON).content(body)) //
          .andExpect(status().isBadRequest());
    }

    verifyNoInteractions(conversations);
  }

  @Test
  public void testLoad() throws Exception
  {
    when(conversations.load("alice", "s1")).thenReturn(List.of( //
        ConversationMessage.builder().conversation(conversation).type(HistoryMessageType.USER).content("How many?").build(), //
        ConversationMessage.builder().conversation(conversation).type(HistoryMessageType.AI).content("3").response("{\"content\":\"3\",\"mapStatement\":\"SELECT\"}").build()));

    mockMvc.perform(get(BASE_URL + "/s1").principal(ALICE)) //
        .andExpect(status().isOk()) //
        .andExpect(jsonPath("$.length()").value(2)) //
        .andExpect(jsonPath("$[0].type").value("USER")) //
        .andExpect(jsonPath("$[0].content").value("How many?")) //
        .andExpect(jsonPath("$[0].response").isEmpty()) //
        .andExpect(jsonPath("$[1].type").value("AI")) //
        .andExpect(jsonPath("$[1].response.mapStatement").value("SELECT"));
  }

  @Test
  public void testLoad_NotFound() throws Exception
  {
    when(conversations.load("alice", "s1")).thenThrow(notFound());

    mockMvc.perform(get(BASE_URL + "/s1").principal(ALICE)).andExpect(status().isNotFound());
  }

  @Test
  public void testRename() throws Exception
  {
    when(conversations.rename("alice", "s1", "Levees")).thenReturn(conversation);

    mockMvc.perform(put(BASE_URL + "/s1").principal(ALICE).contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"Levees\"}")) //
        .andExpect(status().isOk()) //
        .andExpect(jsonPath("$.title").value("Levees"));
  }

  @Test
  public void testRename_RejectsBlankAndOverlongTitles() throws Exception
  {
    for (String title : List.of(" ", "x".repeat(256)))
    {
      mockMvc.perform(put(BASE_URL + "/s1").principal(ALICE).contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"" + title + "\"}")) //
          .andExpect(status().isBadRequest());
    }

    verifyNoInteractions(conversations);
  }

  @Test
  public void testDelete() throws Exception
  {
    mockMvc.perform(delete(BASE_URL + "/s1").principal(ALICE)).andExpect(status().isNoContent());

    verify(conversations).delete("alice", "s1");
  }

  @Test
  public void testDelete_NotFound() throws Exception
  {
    doThrow(notFound()).when(conversations).delete("alice", "s1");

    mockMvc.perform(delete(BASE_URL + "/s1").principal(ALICE)).andExpect(status().isNotFound());
  }
}
