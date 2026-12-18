/**
 * Copyright 2020 The Department of Interior
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not
 * use this file except in compliance with the License. You may obtain a copy of
 * the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations under
 * the License.
 */
package net.geoprism.geoai.explorer.web.controller;

import java.security.Principal;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import net.geoprism.geoai.explorer.core.dto.ConversationDTO;
import net.geoprism.geoai.explorer.core.dto.ConversationMessageDTO;
import net.geoprism.geoai.explorer.core.model.AssistantRequest;
import net.geoprism.geoai.explorer.core.model.ConversationType;
import net.geoprism.geoai.explorer.core.model.JobStatusResponse;
import net.geoprism.geoai.explorer.core.model.Message;
import net.geoprism.geoai.explorer.core.model.PromptRequest;
import net.geoprism.geoai.explorer.core.model.ReportSelection;
import net.geoprism.geoai.explorer.core.service.AsyncJobService;
import net.geoprism.geoai.explorer.core.service.ChatService;
import net.geoprism.geoai.explorer.core.service.ConversationService;

@RestController
@Validated
@RequestMapping("/api/chat")
public class ChatController
{
  private static final Logger log            = LoggerFactory.getLogger(ChatController.class);

  /*
   * Who conversations belong to when authentication is disabled (the dev
   * profile)
   */
  static final String         ANONYMOUS_USER = "anonymous";

  @Autowired
  private ChatService service;

  @Autowired
  private ConversationService conversations;

  @Autowired
  private AsyncJobService jobs;

  @PostMapping("/prompt")
  @ResponseBody
  public ResponseEntity<Message> prompt(@RequestBody PromptRequest request, Principal principal)
  {
    Message response = this.service.prompt(request.getSessionId(), request.getHistory(), request.getPrompt());

    this.record(username(principal), ConversationType.EXPLORATION, request, response);

    return new ResponseEntity<Message>(response, HttpStatus.OK);
  }

  /*
   * The chat agent invokes a Bedrock AgentCore harness that can take up to
   * several minutes to respond -- well beyond the load balancer's 60
   * second idle timeout, which was causing 504 Gateway Timeout errors on
   * this endpoint. Rather than blocking the request thread, this kicks the
   * work off in the background (see AsyncJobService) and immediately hands
   * the caller a job id to poll via promptStatus() below.
   */
  @PostMapping("/prompt/start")
  @ResponseBody
  public ResponseEntity<Map<String, String>> startPrompt(@RequestBody PromptRequest request, Principal principal)
  {
    // Read here because the job runs on a thread without the user's login
    String username = username(principal);

    String jobId = this.jobs.submit(() -> {
      Message response = this.service.prompt(request.getSessionId(), request.getHistory(), request.getPrompt());

      this.record(username, ConversationType.EXPLORATION, request, response);

      return response;
    });

    return new ResponseEntity<Map<String, String>>(Map.of("jobId", jobId), HttpStatus.ACCEPTED);
  }

  @GetMapping("/prompt/status/{jobId}")
  @ResponseBody
  public ResponseEntity<JobStatusResponse> promptStatus(@PathVariable(name = "jobId") String jobId)
  {
    return new ResponseEntity<JobStatusResponse>(this.jobs.getStatus(jobId), HttpStatus.OK);
  }

  /*
   * See startPrompt() above -- getLocations() also invokes a Bedrock
   * AgentCore harness (to translate the chat history into a SPARQL
   * statement) and can exceed the load balancer's 60 second timeout, so it
   * gets the same background-job treatment.
   */
  @PostMapping("/assistant/start")
  @ResponseBody
  public ResponseEntity<Map<String, String>> startAssistant(@RequestBody AssistantRequest request, Principal principal)
  {
    // Read here because the job runs on a thread without the user's login
    String username = username(principal);

    String jobId = this.jobs.submit(() -> {
      Message response = this.service.assistant(request.getSessionId(), request.getHistory(), request.getPrompt(), request.getTemplateId(), request.getProjectId());

      this.record(username, ConversationType.REPORT, request, response);

      return response;
    });

    return new ResponseEntity<Map<String, String>>(Map.of("jobId", jobId), HttpStatus.ACCEPTED);
  }

  @GetMapping("/assistant/status/{jobId}")
  @ResponseBody
  public ResponseEntity<JobStatusResponse> getAssistantStatus(@PathVariable(name = "jobId") String jobId)
  {
    return new ResponseEntity<JobStatusResponse>(this.jobs.getStatus(jobId), HttpStatus.OK);
  }

  /** The logged-in user's conversations, newest first. */
  @GetMapping("/conversations")
  public List<ConversationDTO> listConversations(Principal principal)
  {
    return this.conversations.list(username(principal)).stream().map(ConversationDTO::from).toList();
  }

  /** The messages of one of the user's conversations, oldest first. */
  @GetMapping("/conversations/{sessionId}")
  public List<ConversationMessageDTO> loadConversation(@PathVariable(name = "sessionId") String sessionId, Principal principal)
  {
    return this.conversations.load(username(principal), sessionId).stream().map(ConversationMessageDTO::from).toList();
  }

  /** What can be changed about a conversation. */
  public record ConversationUpdate(@NotBlank @Size(max = 255) String title)
  {
  }

  @PutMapping("/conversations/{sessionId}")
  public ConversationDTO renameConversation(@PathVariable(name = "sessionId") String sessionId, @Valid @RequestBody ConversationUpdate update, Principal principal)
  {
    return ConversationDTO.from(this.conversations.rename(username(principal), sessionId, update.title()));
  }

  /**
   * A report setup to save. The title is used only when this creates the
   * conversation. The selection isn't validated as complete: a setup can be
   * saved before a template or project is picked.
   */
  public record ReportSelectionUpdate(@NotBlank @Size(max = 255) String title, @NotNull ReportSelection reportSelection)
  {
  }

  @PutMapping("/conversations/{sessionId}/report-selection")
  public ConversationDTO saveReportSelection(@PathVariable(name = "sessionId") String sessionId, @Valid @RequestBody ReportSelectionUpdate update, Principal principal)
  {
    return ConversationDTO.from(this.conversations.saveReportSelection(username(principal), sessionId, update.title(), update.reportSelection()));
  }

  @DeleteMapping("/conversations/{sessionId}")
  public ResponseEntity<Void> deleteConversation(@PathVariable(name = "sessionId") String sessionId, Principal principal)
  {
    this.conversations.delete(username(principal), sessionId);

    return ResponseEntity.noContent().build();
  }

  private static String username(Principal principal)
  {
    return principal != null ? principal.getName() : ANONYMOUS_USER;
  }

  /*
   * Saves the turn. The user has already waited up to several minutes for the
   * answer, so a failure to save it is logged rather than costing them the
   * answer.
   */
  private void record(String username, ConversationType type, PromptRequest request, Message response)
  {
    try
    {
      this.conversations.recordTurn(username, request.getSessionId(), type, request.getPrompt(), response);
    }
    catch (RuntimeException e)
    {
      log.error("Unable to save a turn of conversation [{}].", request.getSessionId(), e);
    }
  }
}
