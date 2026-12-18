package net.geoprism.geoai.explorer.core.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import net.geoprism.geoai.explorer.core.config.AppProperties;
import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.model.HistoryMessage;
import net.geoprism.geoai.explorer.core.model.Message;
import net.geoprism.geoai.explorer.core.model.PromptResponse;
import net.geoprism.geoai.explorer.core.model.ReportTemplate;
import net.geoprism.geoai.explorer.core.model.Section;
import net.geoprism.geoai.explorer.core.model.SectionData;
import net.geoprism.geoai.explorer.core.model.ToolResponse;
import net.geoprism.geoai.explorer.core.service.format.LocationHandles;
import net.geoprism.geoai.explorer.core.service.format.ResponseFormat;
import net.geoprism.geoai.explorer.core.service.format.ResponseFormatResolver;
import net.geoprism.geoai.explorer.core.service.prompt.ChatPromptService;
import net.geoprism.geoai.explorer.core.service.prompt.ReportPromptService;
import software.amazon.awssdk.http.nio.netty.NettyNioAsyncHttpClient;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreAsyncClient;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessBedrockApiFormat;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessBedrockModelConfig;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessContentBlock;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessContentBlockDelta;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessContentBlockDeltaEvent;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessContentBlockStart;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessContentBlockStartEvent;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessConversationRole;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessMessage;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessMessageStartEvent;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessMessageStopEvent;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessMetadataEvent;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessModelConfiguration;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessSystemContentBlock;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessTool;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessToolResultBlock;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessToolResultContentBlock;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessToolUseStatus;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessToolUseType;
import software.amazon.awssdk.services.bedrockagentcore.model.InvokeHarnessRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.InvokeHarnessResponseHandler;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Service
public class BedrockService
{
  private static final Logger log                 = LoggerFactory.getLogger(BedrockService.class);

  private static final int    MAX_TOOL_ROUNDS     = 10;

  private static final int    MAX_TIMEOUT_MINUTES = 5;

  private static final int    MAX_RAW_EVENTS      = 200;

  /** See the allowedTools comment in doInvokeHarness. */
  private static final String ALLOWED_TOOLS       = "*";

  private record ToolCall(String toolUseId, String name, StringBuilder input)
  {
  }

  /**
   * @param modelText
   *          The tool result as the model sees it (with location handles in
   *          place of URIs, when the response format uses them).
   */
  private record ToolExecution(ToolCall call, HarnessToolUseStatus status, ToolResponse response, String modelText)
  {
    HarnessContentBlock toContentBlock()
    {
      return HarnessContentBlock.builder() //
          .toolResult(HarnessToolResultBlock.builder() //
              .toolUseId(call.toolUseId()) //
              .type(HarnessToolUseType.TOOL_USE) //
              .status(status) //
              .content(HarnessToolResultContentBlock.builder() //
                  .text(modelText) //
                  .build())
              .build())
          .build();
    }
  }

  private record HarnessResult(String text, List<ToolResponse> toolResponses)
  {
  }

  private static class HarnessTurn
  {
    final StringBuilder          text             = new StringBuilder();

    final Map<Integer, ToolCall> messageToolCalls = new ConcurrentHashMap<>();

    volatile List<ToolCall>      pendingToolCalls = List.of();

    volatile String              stopReason;

    volatile String              finalMessage     = "";

    volatile int                 reasoningChars;

    /** The reasoning text of the current message, for diagnosing empty answers. */
    final StringBuilder          reasoning        = new StringBuilder();

    /**
     * One line per model message in this stream. A single invocation can hold
     * several messages, and the fields above describe only the last one.
     */
    final List<String>           messages         = new CopyOnWriteArrayList<>();

    /** How many events of each type the stream delivered. */
    final Map<String, Integer>   eventCounts      = new ConcurrentHashMap<>();

    /**
     * Every event as the SDK prints it (abbreviated, at most MAX_RAW_EVENTS),
     * logged when the harness returns no answer.
     */
    final List<String>           rawEvents        = new CopyOnWriteArrayList<>();

    volatile Integer             inputTokens;

    volatile Integer             outputTokens;

    volatile Integer             cacheReadTokens;

    volatile Integer             cacheWriteTokens;
  }

  /**
   * Observers of harness activity. Production registers none; the LLM
   * evaluation suite registers a recorder.
   */
  @Autowired(required = false)
  private List<HarnessTraceListener> traceListeners = List.of();

  @Autowired
  private AppProperties       properties;

  @Autowired
  private ChatPromptService   chatPromptService;

  @Autowired
  private ReportPromptService reportPromptService;

  @Autowired
  private ReportTemplateService reportTemplateService;

  @Autowired
  private ProjectService        projectService;

  @Autowired
  private ToolService         toolService;

  @Autowired
  private ResponseFormatResolver responseFormats;

  /**
   * @param sessionId The conversation's ID, as the browser holds it. Only
   *          echoed back and logged: the harness is not asked to remember
   *          anything under it (see below).
   * @param history The conversation so far, oldest first, not including
   *          inputText.
   */
  public Message prompt(String sessionId, List<HistoryMessage> history, String inputText) throws InterruptedException, ExecutionException, TimeoutException
  {
    try
    {
      Message message = doPrompt(sessionId, history, inputText);

      trace(listener -> listener.onPromptSuccess(message));

      return message;
    }
    catch (InterruptedException | ExecutionException | TimeoutException | RuntimeException e)
    {
      trace(listener -> listener.onPromptFailure(e));

      throw e;
    }
  }

  private Message doPrompt(String sessionId, List<HistoryMessage> history, String inputText) throws InterruptedException, ExecutionException, TimeoutException
  {
    /*
     * AgentCore Memory is disabled in the deployed environment, so a harness
     * session forgets the conversation once its VM goes idle (~15 minutes).
     * Instead of reusing a session, every turn (and every retry of a turn)
     * runs in a fresh one and is sent the conversation itself. Reusing the
     * conversation's ID here would make a still-warm session see the earlier
     * turns twice: once from its own state and once from the history.
     */
    String harnessSessionId = UUID.randomUUID().toString();

    /*
     * The response format decides how the answer is requested (model settings
     * and the output section of the prompt) and how it is parsed, and whether
     * tool results use short location handles instead of full URIs.
     */
    ResponseFormat format = responseFormats.get();
    LocationHandles handles = format.handles();

    /*
     * Earlier answers hold full URIs in their links: give the model the same
     * handles it is asked to write.
     */
    List<HarnessMessage> messages = HarnessHistory.toHarnessMessages(shortenLinks(history, handles), inputText);

    log.info("Invoking chat AgentCore harness for conversation {} in harness session {} with {} message(s)", sessionId, harnessSessionId, messages.size());

    HarnessModelConfiguration model = HarnessModelConfiguration.builder() //
        .bedrockModelConfig(format.modelConfig(properties.getBedrockModel())) //
        .build();

    HarnessResult result = invokeHarness( //
        properties.getChatAgentHarnessArn(), //
        properties.getChatAgentHarnessEndpoint(), //
        harnessSessionId, //
        chatPromptService.getPrompt(), //
        messages, //
        model, //
        toolService.getPromptTools(), //
        handles);

    log.debug("Chat response ({} format): {}", format.name(), result.text());

    PromptResponse response = format.parse(result.text(), handles);

    String value = response.getText();

    // String reasoning = extractReasoning(value);
    // value = stripReasoning(value);

    // boolean mappable = value.contains("#mapit");
    //
    // boolean ambiguous = !mappable && ( ( locationFound &&
    // value.toLowerCase().contains("#ambiguous") ) ||
    // value.toLowerCase().contains("i found multiple") );

    Message message = new Message();
    message.setReasoning(response.getReasoning());
    message.setContent(value.replaceFirst("<name>(.*?)<\\/name>", "").trim());

    /*
     * Echo the conversation's ID, not the per-turn harness session ID.
     */
    String mapStatement = MapStatementValidator.validate(response.getMapStatement());

    message.setSessionId(sessionId);
    message.setAmbiguous(response.getAmbiguous());
    message.setLocation(response.getLocation());
    message.setMapStatement(mapStatement);
    message.setMapDescription(mapStatement != null ? response.getMapDescription() : null);
    message.setMappable(mapStatement != null);
    message.setStatements(result.toolResponses()
        .stream() //
        .filter(t -> t.getName().equals(ToolService.QUERY_TOOL))
        .map(t -> t.getStatement())
        .filter(s -> StringUtils.isNotBlank(s))
        .toList());

    checkNumbersAreGrounded(message.getContent(), history, inputText, result.toolResponses());

    return message;
  }

  /**
   * An answer given without running any tool can only restate numbers it was
   * given (by the conversation, the question or the prompt), or combine those
   * of the conversation and the question's single digits. Throws when it
   * holds one from nowhere, so that ChatService retries the turn instead of
   * showing invented figures. A turn that ran a tool is not checked: its
   * answer may be derived from the tool's output.
   */
  private void checkNumbersAreGrounded(String content, List<HistoryMessage> history, String inputText, List<ToolResponse> toolResponses)
  {
    if (!toolResponses.isEmpty())
    {
      return;
    }

    List<String> earlier = new ArrayList<>();

    if (history != null)
    {
      history.stream().filter(m -> m != null).forEach(m -> earlier.add(m.getContent()));
    }

    List<String> ungrounded = UngroundedNumbers.find(content, inputText, earlier, List.of(chatPromptService.getPrompt()));

    if (!ungrounded.isEmpty())
    {
      throw new UngroundedNumbersException(content, ungrounded);
    }
  }

  public String report(String sessionId, SectionData selection) throws InterruptedException, ExecutionException, TimeoutException
  {
    return report(sessionId, selection, null);
  }

  /**
   * Writes one section of a report. Throws {@link UngroundedNumbersException}
   * when the section holds a figure that none of its facts explain, so that
   * ReportService retries it instead of putting invented figures in a report.
   *
   * @param retryNote
   *          told to the writer after the request on a retry, saying why the
   *          last attempt was rejected; or null
   */
  public String report(String sessionId, SectionData selection, String retryNote) throws InterruptedException, ExecutionException, TimeoutException
  {
    /*
     * Everything the writer needs goes in the request: the project, the
     * template's context, the one section to write, and its facts. A writer
     * left to fetch them with tools sometimes doesn't (and writes the section
     * as if the facts had no figures), and a whole template is big enough
     * that the harness offloads it, so the writer can't find its section.
     */
    List<Map<String, Object>> facts = toolService.getSectionFacts(selection.getFactIds());
    ReportTemplate template = selection.getTemplateId() == null ? null : reportTemplateService.get(selection.getTemplateId());
    Section templateSection = template == null ? null : template.getSections().stream().filter(s -> s.getName() != null && s.getName().equals(selection.getName())).findFirst().orElse(null);
    String project = selection.getProjectId() == null ? null : projectService.findById(selection.getProjectId()).map(p -> p.getName()).orElse(null);

    ObjectNode request = JsonMapper.shared().valueToTree(selection);
    request.put("project", project);

    if (template != null)
    {
      ObjectNode templateNode = request.putObject("template");
      templateNode.put("name", template.getName());
      templateNode.put("description", template.getDescription());
      templateNode.set("notes", JsonMapper.shared().valueToTree(template.getNotes()));
      templateNode.set("references", JsonMapper.shared().valueToTree(template.getReferences()));
    }

    if (templateSection != null)
    {
      request.set("section", JsonMapper.shared().valueToTree(templateSection));
    }

    request.set("facts", JsonMapper.shared().valueToTree(facts));

    String inputText = JsonMapper.shared().writeValueAsString(request);

    if (StringUtils.isNotBlank(retryNote))
    {
      inputText = inputText + "\n\n" + retryNote;
    }

    String response = invokeHarness( //
        properties.getChatAgentHarnessArn(), //
        properties.getChatAgentHarnessEndpoint(), //
        UUID.randomUUID().toString(), //
        reportPromptService.getReportGenerationPrompt(), //
        HarnessHistory.toHarnessMessages(List.of(), inputText), //
        reportModel(), //
        toolService.getReportTools(), //
        LocationHandles.NONE).text();

    String section = SectionNumbers.stripIllustrations(stripBeforeHeading(stripCodeFence(response), selection.getName()));

    try
    {
      checkSectionNumbersAreGrounded(section, selection, facts, template, templateSection, project);
    }
    catch (UngroundedNumbersException e)
    {
      trace(listener -> listener.onPromptFailure(e));

      throw e;
    }

    return section;
  }

  /**
   * Every figure of a section must come from its facts or the user's notes, as
   * they state it or worked out from their figures; or be stated by the
   * template's text other than the example, which describes another project.
   * See {@link SectionNumbers}. The retry note is not a source: it names the
   * rejected figures.
   */
  private void checkSectionNumbersAreGrounded(String section, SectionData selection, List<Map<String, Object>> facts, ReportTemplate template, Section templateSection, String project)
  {
    List<String> factText = new ArrayList<>();

    facts.forEach(fact -> {
      factText.add(String.valueOf(fact.get("name")));
      factText.add(String.valueOf(fact.get("description")));
      factText.add(String.valueOf(fact.get("text")));
    });

    List<String> reference = new ArrayList<>(SectionNumbers.templateText(template, templateSection));
    reference.add(project);
    reference.add(String.valueOf(selection.getProjectId()));
    reference.add(String.valueOf(selection.getFactIds()));

    List<String> ungrounded = SectionNumbers.ungrounded(section, factText, selection.getNotes(), reference);

    if (!ungrounded.isEmpty())
    {
      throw new UngroundedNumbersException("Report section '" + selection.getName() + "' has figures that come from none of its facts: " + ungrounded, section, ungrounded);
    }
  }

  /**
   * @param history The conversation so far, oldest first, not including
   *          inputText. Like the chat agent, every turn runs in a fresh harness
   *          session and is sent the conversation itself.
   * @param templateId The id of the report template the user has selected, or
   *          null if none is selected.
   * @param projectId The id of the project the user has selected, or null if
   *          none is selected.
   */
  public Message assistant(String sessionId, List<HistoryMessage> history, String inputText, String templateId, Long projectId) throws InterruptedException, ExecutionException, TimeoutException
  {
    HarnessResult result = invokeHarness( //
        properties.getChatAgentHarnessArn(), //
        properties.getChatAgentHarnessEndpoint(), //
        UUID.randomUUID().toString(), //
        reportPromptService.getReportAssistantPrompt(templateId, projectId), //
        HarnessHistory.toHarnessMessages(history, inputText), //
        reportModel(), //
        toolService.getReportTools(), //
        LocationHandles.NONE);

    Message message = new Message();
    message.setContent(result.text());
    message.setSessionId(sessionId);

    // When the assistant proposed more than once, the last proposal stands
    result.toolResponses().stream() //
        .map(ToolResponse::getReportSelection) //
        .filter(selection -> selection != null) //
        .reduce((first, second) -> second) //
        .ifPresent(message::setReportSelection);

    return message;
  }

  /**
   * The configured model for the report agents, rather than whatever model the
   * harness is configured with in AWS. Their answers are plain markdown, so no
   * response format applies.
   */
  private HarnessModelConfiguration reportModel()
  {
    return HarnessModelConfiguration.builder() //
        .bedrockModelConfig(HarnessBedrockModelConfig.builder() //
            .modelId(properties.getBedrockModel()) //
            .apiFormat(HarnessBedrockApiFormat.CONVERSE_STREAM) //
            .temperature(0f) //
            .build()) //
        .build();
  }

  /**
   * The history with the links of earlier answers shortened into handles.
   */
  private static List<HistoryMessage> shortenLinks(List<HistoryMessage> history, LocationHandles handles)
  {
    if (history == null)
    {
      return List.of();
    }

    return history.stream() //
        .filter(message -> message != null) //
        .map(message -> new HistoryMessage(message.getType(), handles.shortenMarkdown(message.getContent()))) //
        .toList();
  }

  private ToolExecution executeToolCall(ToolCall call, LocationHandles handles)
  {
    long start = System.currentTimeMillis();

    ToolExecution execution = doExecuteToolCall(call, handles);

    long millis = System.currentTimeMillis() - start;

    trace(listener -> listener.onToolExecuted(new HarnessTraceListener.ToolExecutionTrace( //
        call.toolUseId(), //
        call.name(), //
        call.input().toString(), //
        execution.status() == HarnessToolUseStatus.SUCCESS, //
        execution.response().getStatement(), //
        execution.modelText(), //
        millis)));

    return execution;
  }

  private ToolExecution doExecuteToolCall(ToolCall call, LocationHandles handles)
  {
    try
    {
      /*
       * The model may refer to objects by handle (and to the graph by its
       * placeholder) in the SPARQL it writes: expand them before running it.
       */
      String rawInput = call.input().isEmpty() ? "{}" : call.input().toString();

      JsonNode input = JsonMapper.shared().readTree(handles.expandSparql(rawInput));

      ToolResponse response = toolService.execute(call.name(), input);

      return new ToolExecution(call, HarnessToolUseStatus.SUCCESS, response, handles.shorten(response.getText()));
    }
    catch (ToolInputException e)
    {
      log.info("Inline tool {} rejected its input: {}", call.name(), e.getMessage());

      ToolResponse response = ToolResponse.builder().name(call.name()).text("Tool error: " + e.getMessage()).build();

      return new ToolExecution(call, HarnessToolUseStatus.ERROR, response, handles.shorten(response.getText()));
    }
    catch (Exception e)
    {
      log.error("Inline tool {} failed", call.name(), e);

      ToolResponse response = ToolResponse.builder().name(call.name()).text("Tool error: " + e.getMessage()).build();

      return new ToolExecution(call, HarnessToolUseStatus.ERROR, response, handles.shorten(response.getText()));
    }
  }

  private HarnessResult invokeHarness(String harnessArn, String endpoint, String sessionId, String systemPrompt, List<HarnessMessage> messages, HarnessModelConfiguration model, List<HarnessTool> tools, LocationHandles handles) throws InterruptedException, ExecutionException, TimeoutException
  {
    trace(listener -> listener.onInvocationStart(sessionId, messages.size()));

    try
    {
      HarnessResult result = doInvokeHarness(harnessArn, endpoint, sessionId, systemPrompt, messages, model, tools, handles);

      trace(listener -> listener.onInvocationEnd(result.text(), null));

      return result;
    }
    catch (InterruptedException | ExecutionException | TimeoutException | RuntimeException e)
    {
      trace(listener -> listener.onInvocationEnd(null, e));

      throw e;
    }
  }

  private HarnessResult doInvokeHarness(String harnessArn, String endpoint, String sessionId, String systemPrompt, List<HarnessMessage> messages, HarnessModelConfiguration model, List<HarnessTool> tools, LocationHandles handles) throws InterruptedException, ExecutionException, TimeoutException
  {
    validateHarnessConfiguration(harnessArn);
    validateSessionId(sessionId);

    List<ToolResponse> toolResponses = new LinkedList<>();

    /*
     * Why each model message of this invocation ended, in order. When there is
     * no answer these say why (e.g. max_tokens, malformed_tool_use).
     */
    List<String> stopReasons = new ArrayList<>();

    /*
     * The first round sends the conversation; later rounds send only the tool
     * results, which the harness session appends to it.
     */
    List<HarnessMessage> nextMessages = messages;

    try (BedrockAgentCoreAsyncClient client = getClient())
    {
      for (int round = 0; round < MAX_TOOL_ROUNDS; round++)
      {
        InvokeHarnessRequest.Builder requestBuilder = InvokeHarnessRequest.builder() //
            .harnessArn(harnessArn) //
            .runtimeSessionId(sessionId) //
            .systemPrompt(HarnessSystemContentBlock.builder() //
                .text(systemPrompt) //
                .build()) //
            .tools(tools) //
            /*
             * The tools above replace the harness's own, but the harness's
             * allowedTools still filters them. A harness configured with an
             * allowlist (CWBI's names only its gateway tools) filters out
             * every request tool, so the model sees no tools and cannot call
             * any. No name or pattern matches a request tool except "*", which
             * lifts the filter: a harness without an allowlist already
             * behaves this way. It also exposes the harness's built-in tools.
             */
            .allowedTools(ALLOWED_TOOLS) //
            .model(model) //
            .messages(nextMessages);

        if (endpoint != null && !endpoint.isBlank())
        {
          requestBuilder.qualifier(endpoint);
        }

        long roundStart = System.currentTimeMillis();

        HarnessTurn turn = streamHarness(client, requestBuilder.build());

        traceRound(round, turn, System.currentTimeMillis() - roundStart);

        stopReasons.add(turn.stopReason);

        log.info("Harness session {} round {} stopped: {} (text: {} chars, reasoning: {} chars, tool calls: {})", sessionId, round + 1, turn.stopReason, turn.text.length(), turn.reasoningChars, turn.pendingToolCalls.size());

        if (!"tool_use".equals(turn.stopReason) || turn.pendingToolCalls.isEmpty())
        {
          if (turn.finalMessage.isBlank())
          {
            String reasons = String.join(", ", stopReasons);

            log.warn("Harness session {} returned no final assistant message. Stop reasons: [{}]. Text of the last message: {}. Reasoning of the last message: {}", sessionId, reasons, abbreviate(turn.text.toString().trim(), 2000), abbreviate(turn.reasoning.toString().trim(), 4000));

            log.warn("Harness session {} events, in order:\n  {}", sessionId, String.join("\n  ", turn.rawEvents));

            throw new GenericRestException("AgentCore harness completed without returning a final assistant message (stop reasons: " + reasons + ").");
          }

          return new HarnessResult(turn.finalMessage, toolResponses);
        }

        List<ToolExecution> executions = turn.pendingToolCalls.stream() //
            .map(call -> executeToolCall(call, handles)) //
            .toList();

        executions.stream() //
            .filter(execution -> execution.status() == HarnessToolUseStatus.SUCCESS) //
            .map(ToolExecution::response) //
            .forEach(toolResponses::add);

        nextMessages = List.of(HarnessMessage.builder() //
            .role(HarnessConversationRole.USER) //
            .content(executions.stream().map(ToolExecution::toContentBlock).toList()) //
            .build());
      }
    }

    throw new GenericRestException("AgentCore harness exceeded the maximum number of tool rounds.");
  }

  private HarnessTurn streamHarness(BedrockAgentCoreAsyncClient client, InvokeHarnessRequest request) throws InterruptedException, ExecutionException, TimeoutException
  {
    HarnessTurn turn = new HarnessTurn();

    InvokeHarnessResponseHandler handler = InvokeHarnessResponseHandler.builder().onEventStream(publisher -> publisher.subscribe(event -> {
      turn.eventCounts.merge(event.getClass().getSimpleName(), 1, Integer::sum);

      if (turn.rawEvents.size() < MAX_RAW_EVENTS)
      {
        turn.rawEvents.add(abbreviate(String.valueOf(event), 1000));
      }

      if (event instanceof HarnessMessageStartEvent)
      {
        turn.text.setLength(0);
        turn.reasoningChars = 0;
        turn.reasoning.setLength(0);
        turn.messageToolCalls.clear();
      }
      else if (event instanceof HarnessContentBlockStartEvent startEvent)
      {
        HarnessContentBlockStart start = startEvent.start();

        if (start != null && start.toolUse() != null)
        {
          turn.messageToolCalls.put(startEvent.contentBlockIndex(), new ToolCall(start.toolUse().toolUseId(), start.toolUse().name(), new StringBuilder()));
        }
      }
      else if (event instanceof HarnessContentBlockDeltaEvent deltaEvent)
      {
        HarnessContentBlockDelta delta = deltaEvent.delta();

        if (delta == null)
        {
          return;
        }

        if (delta.type() == HarnessContentBlockDelta.Type.TEXT && delta.text() != null)
        {
          turn.text.append(delta.text());
        }
        else if (delta.type() == HarnessContentBlockDelta.Type.REASONING_CONTENT && delta.reasoningContent() != null && delta.reasoningContent().text() != null)
        {
          turn.reasoningChars += delta.reasoningContent().text().length();
          turn.reasoning.append(delta.reasoningContent().text());
        }
        else if (delta.type() == HarnessContentBlockDelta.Type.TOOL_USE && delta.toolUse() != null)
        {
          ToolCall call = turn.messageToolCalls.get(deltaEvent.contentBlockIndex());

          if (call != null && delta.toolUse().input() != null)
          {
            call.input().append(delta.toolUse().input()); // JSON arrives in
                                                          // fragments
          }
        }
      }
      else if (event instanceof HarnessMetadataEvent metadataEvent && metadataEvent.usage() != null)
      {
        log.debug("Harness model call usage: inputTokens={} outputTokens={}", metadataEvent.usage().inputTokens(), metadataEvent.usage().outputTokens());

        turn.inputTokens = sum(turn.inputTokens, metadataEvent.usage().inputTokens());
        turn.outputTokens = sum(turn.outputTokens, metadataEvent.usage().outputTokens());
        turn.cacheReadTokens = sum(turn.cacheReadTokens, metadataEvent.usage().cacheReadInputTokens());
        turn.cacheWriteTokens = sum(turn.cacheWriteTokens, metadataEvent.usage().cacheWriteInputTokens());
      }
      else if (event instanceof HarnessMessageStopEvent stopEvent)
      {
        turn.stopReason = stopEvent.stopReasonAsString();
        turn.pendingToolCalls = List.copyOf(turn.messageToolCalls.values());

        turn.messages.add("#" + (turn.messages.size() + 1) + " stop=" + turn.stopReason + " text=" + turn.text.length() + " reasoning=" + turn.reasoningChars + " toolUses=" + turn.pendingToolCalls.stream().map(ToolCall::name).toList());

        if ("end_turn".equals(turn.stopReason))
        {
          turn.finalMessage = turn.text.toString().trim();
        }
      }
    })).onError(error -> log.error("Error invoking AgentCore harness", error)).build();

    client.invokeHarness(request, handler).get(MAX_TIMEOUT_MINUTES, TimeUnit.MINUTES);

    log.info("Harness session {} stream held {} model message(s): {}; events: {}", request.runtimeSessionId(), turn.messages.size(), turn.messages, turn.eventCounts);

    return turn;
  }

  private static Integer sum(Integer total, Integer value)
  {
    if (value == null)
    {
      return total;
    }

    return total == null ? value : total + value;
  }

  private void traceRound(int round, HarnessTurn turn, long millis)
  {
    if (traceListeners.isEmpty())
    {
      return;
    }

    List<HarnessTraceListener.ToolCallTrace> calls = turn.pendingToolCalls.stream() //
        .map(call -> new HarnessTraceListener.ToolCallTrace(call.toolUseId(), call.name(), call.input().toString())) //
        .toList();

    HarnessTraceListener.RoundTrace trace = new HarnessTraceListener.RoundTrace(round, turn.stopReason, turn.text.toString(), turn.reasoningChars, calls, turn.inputTokens, turn.outputTokens, turn.cacheReadTokens, turn.cacheWriteTokens, millis);

    trace(listener -> listener.onRound(trace));
  }

  /**
   * Notifies every trace listener. A failing listener is logged and ignored so
   * it can never affect a chat request.
   */
  private void trace(Consumer<HarnessTraceListener> notification)
  {
    for (HarnessTraceListener listener : traceListeners)
    {
      try
      {
        notification.accept(listener);
      }
      catch (RuntimeException e)
      {
        log.warn("Harness trace listener {} failed", listener.getClass().getName(), e);
      }
    }
  }

  private static String abbreviate(String text, int max)
  {
    if (text == null || text.isEmpty())
    {
      return "(none)";
    }

    return text.length() <= max ? text : text.substring(0, max) + "... (" + text.length() + " chars)";
  }

  private boolean isValidSessionId(String sessionId)
  {
    return sessionId != null && sessionId.length() >= 33 && sessionId.length() <= 100 && sessionId.matches("[a-zA-Z0-9][a-zA-Z0-9-_]*");
  }

  private void validateHarnessConfiguration(String harnessArn)
  {
    if (harnessArn == null || harnessArn.isBlank())
    {
      throw new GenericRestException("The Bedrock AgentCore harness ARN must be configured before invocation.");
    }
  }

  private void validateSessionId(String sessionId)
  {
    if (!isValidSessionId(sessionId))
    {
      throw new GenericRestException("The AgentCore harness session ID must contain between " + "33 and 100 characters and may contain only letters, " + "numbers, hyphens and underscores.");
    }
  }

  /**
   * A section starts with its name as a heading. gpt-oss sometimes writes its
   * reasoning first and runs the heading onto the end of it ("Let's craft.#
   * National Economic Development..."), so drop everything before the last
   * heading with the section's name, wherever it starts.
   */
  static String stripBeforeHeading(String section, String name)
  {
    if (section == null || name == null || name.isBlank())
    {
      return section;
    }

    Matcher matcher = Pattern.compile("#{1,6}[ \\t]*\\**[ \\t]*" + Pattern.quote(name.trim()), Pattern.CASE_INSENSITIVE).matcher(section);
    int start = -1;

    while (matcher.find())
    {
      start = matcher.start();
    }

    if (start > 0)
    {
      log.warn("Dropping text before the '{}' report section heading: {}", name, section.substring(0, start));

      return section.substring(start);
    }

    return section;
  }

  private String stripCodeFence(String response)
  {
    String text = response.trim();

    if (text.startsWith("```"))
    {
      text = text.replaceFirst("^```(?:sparql|sql)?\\s*", "");

      text = text.replaceFirst("\\s*```$", "");

      text = text.trim();
    }

    return text;
  }

  private BedrockAgentCoreAsyncClient getClient()
  {
    Duration timeout = Duration.ofMinutes(MAX_TIMEOUT_MINUTES);

    return BedrockAgentCoreAsyncClient.builder() //
        .region(properties.getBedrockRegion()) //
        .credentialsProvider(properties.getCredentialsProvider()) //
        .httpClientBuilder(NettyNioAsyncHttpClient.builder() //
            .readTimeout(timeout)) //
        .overrideConfiguration(configuration -> {
          configuration.apiCallTimeout(timeout);
          configuration.apiCallAttemptTimeout(timeout);
        })
        .build();
  }
}