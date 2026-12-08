package net.geoprism.geoai.explorer.core.service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import net.geoprism.geoai.explorer.core.config.AppProperties;
import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.model.Message;
import net.geoprism.geoai.explorer.core.model.PromptResponse;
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

@Service
public class BedrockService
{
  private static final Logger log                 = LoggerFactory.getLogger(BedrockService.class);

  private static final int    MAX_TOOL_ROUNDS     = 10;

  private static final int    MAX_TIMEOUT_MINUTES = 5;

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
  }

  @Autowired
  private AppProperties       properties;

  @Autowired
  private ChatPromptService   chatPromptService;

  @Autowired
  private ReportPromptService reportPromptService;

  @Autowired
  private ToolService         toolService;

  @Autowired
  private ResponseFormatResolver responseFormats;

  public Message prompt(String sessionId, String inputText) throws InterruptedException, ExecutionException, TimeoutException
  {
    String harnessSessionId = normalizeSessionId(sessionId);

    /*
     * The response format decides how the answer is requested (model settings
     * and the output section of the prompt) and how it is parsed, and whether
     * tool results use short location handles instead of full URIs.
     */
    ResponseFormat format = responseFormats.get();
    LocationHandles handles = format.handles(harnessSessionId);

    HarnessModelConfiguration model = HarnessModelConfiguration.builder() //
        .bedrockModelConfig(format.modelConfig(properties.getBedrockModel())) //
        .build();

    HarnessResult result = invokeHarness( //
        properties.getChatAgentHarnessArn(), //
        properties.getChatAgentHarnessEndpoint(), //
        harnessSessionId, //
        chatPromptService.getPrompt(), //
        inputText, //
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
     * Preserve your application's original session ID rather than exposing the
     * normalized AgentCore session ID.
     */
    String mapStatement = MapStatementValidator.validate(response.getMapStatement());

    message.setSessionId(sessionId);
    message.setAmbiguous(response.getAmbiguous());
    message.setLocation(response.getLocation());
    message.setMapStatement(mapStatement);
    message.setMappable(mapStatement != null);
    message.setStatements(result.toolResponses()
        .stream() //
        .filter(t -> t.getName().equals(ToolService.QUERY_TOOL))
        .map(t -> t.getStatement())
        .filter(s -> StringUtils.isNotBlank(s))
        .toList());

    return message;
  }

  public String report(String sessionId, SectionData selection) throws InterruptedException, ExecutionException, TimeoutException
  {
    String inputText = JsonMapper.shared().writeValueAsString(selection);

    String response = invokeHarness( //
        properties.getChatAgentHarnessArn(), //
        properties.getChatAgentHarnessEndpoint(), //
        UUID.randomUUID().toString(), //
        reportPromptService.getReportGenerationPrompt(), //
        inputText, //
        reportModel(), //
        toolService.getReportTools(), //
        LocationHandles.NONE).text();

    return stripBeforeHeading(stripCodeFence(response), selection.getName());
  }

  public Message assistant(String sessionId, String inputText) throws InterruptedException, ExecutionException, TimeoutException
  {
    String response = invokeHarness( //
        properties.getChatAgentHarnessArn(), //
        properties.getChatAgentHarnessEndpoint(), //
        reportSessionId(sessionId), //
        reportPromptService.getReportAssistantPrompt(), //
        inputText, //
        reportModel(), //
        toolService.getReportTools(), //
        LocationHandles.NONE).text();

    Message message = new Message();
    message.setContent(response);
    message.setSessionId(sessionId);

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
   * The harness session of the report assistant for a chat session. It is
   * stable, so the assistant keeps the conversation across turns, and distinct
   * from the chat agent's session, so the two conversations do not mix.
   */
  static String reportSessionId(String sessionId)
  {
    if (sessionId == null || sessionId.isBlank())
    {
      return "report-" + UUID.randomUUID();
    }

    return "report-" + UUID.nameUUIDFromBytes(sessionId.getBytes(StandardCharsets.UTF_8));
  }

  private ToolExecution executeToolCall(ToolCall call, LocationHandles handles)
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
    catch (Exception e)
    {
      log.error("Inline tool {} failed", call.name(), e);

      ToolResponse response = ToolResponse.builder().name(call.name()).text("Tool error: " + e.getMessage()).build();

      return new ToolExecution(call, HarnessToolUseStatus.ERROR, response, handles.shorten(response.getText()));
    }
  }

  private HarnessResult invokeHarness(String harnessArn, String endpoint, String sessionId, String systemPrompt, String inputText, HarnessModelConfiguration model, List<HarnessTool> tools, LocationHandles handles) throws InterruptedException, ExecutionException, TimeoutException
  {
    validateHarnessConfiguration(harnessArn);
    validateSessionId(sessionId);

    List<ToolResponse> toolResponses = new LinkedList<>();

    HarnessMessage nextMessage = HarnessMessage.builder() //
        .role(HarnessConversationRole.USER) //
        .content(HarnessContentBlock.builder().text(inputText).build()) //
        .build();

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
            .model(model) //
            .messages(nextMessage);

        if (endpoint != null && !endpoint.isBlank())
        {
          requestBuilder.qualifier(endpoint);
        }

        HarnessTurn turn = streamHarness(client, requestBuilder.build());

        if (!"tool_use".equals(turn.stopReason) || turn.pendingToolCalls.isEmpty())
        {
          if (turn.finalMessage.isBlank())
          {
            throw new GenericRestException("AgentCore harness completed without returning a final assistant message.");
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

        nextMessage = HarnessMessage.builder() //
            .role(HarnessConversationRole.USER) //
            .content(executions.stream().map(ToolExecution::toContentBlock).toList()) //
            .build();
      }
    }

    throw new GenericRestException("AgentCore harness exceeded the maximum number of tool rounds.");
  }

  private HarnessTurn streamHarness(BedrockAgentCoreAsyncClient client, InvokeHarnessRequest request) throws InterruptedException, ExecutionException, TimeoutException
  {
    HarnessTurn turn = new HarnessTurn();

    InvokeHarnessResponseHandler handler = InvokeHarnessResponseHandler.builder().onEventStream(publisher -> publisher.subscribe(event -> {
      if (event instanceof HarnessMessageStartEvent)
      {
        turn.text.setLength(0);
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
      }
      else if (event instanceof HarnessMessageStopEvent stopEvent)
      {
        turn.stopReason = stopEvent.stopReasonAsString();
        turn.pendingToolCalls = List.copyOf(turn.messageToolCalls.values());

        if ("end_turn".equals(turn.stopReason))
        {
          turn.finalMessage = turn.text.toString().trim();
        }
      }
    })).onError(error -> log.error("Error invoking AgentCore harness", error)).build();

    client.invokeHarness(request, handler).get(MAX_TIMEOUT_MINUTES, TimeUnit.MINUTES);

    return turn;
  }

  private String normalizeSessionId(String sessionId)
  {
    /*
     * AgentCore harness session IDs must contain 33–100 characters and match
     * [a-zA-Z0-9][a-zA-Z0-9-_]*.
     */
    if (isValidSessionId(sessionId))
    {
      return sessionId;
    }

    String prefix = sessionId == null || sessionId.isBlank() ? "session" : sessionId.replaceAll("[^a-zA-Z0-9_-]", "_");

    if (!Character.isLetterOrDigit(prefix.charAt(0)))
    {
      prefix = "session-" + prefix;
    }

    /*
     * Avoid exceeding AgentCore's 100-character maximum after adding the UUID.
     */
    int maximumPrefixLength = 100 - 1 - 36;

    if (prefix.length() > maximumPrefixLength)
    {
      prefix = prefix.substring(0, maximumPrefixLength);
    }

    return prefix + "-" + UUID.randomUUID();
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