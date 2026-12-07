/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import net.geoprism.geoai.explorer.core.config.AppProperties;
import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.model.History;
import net.geoprism.geoai.explorer.core.model.HistoryMessage;
import net.geoprism.geoai.explorer.core.model.Message;
import net.geoprism.geoai.explorer.core.service.prompt.ChatPromptService;
import net.geoprism.geoai.explorer.core.service.prompt.MapItPromptService;
import software.amazon.awssdk.http.nio.netty.NettyNioAsyncHttpClient;
import software.amazon.awssdk.services.bedrockagentcore.BedrockAgentCoreAsyncClient;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessContentBlockDelta;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessContentBlockDeltaEvent;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessMessage;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessMessageStartEvent;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessMessageStopEvent;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessSystemContentBlock;
import software.amazon.awssdk.services.bedrockagentcore.model.InvokeHarnessRequest;
import software.amazon.awssdk.services.bedrockagentcore.model.InvokeHarnessResponseHandler;

@Service
public class BedrockService
{
  private static final int MAX_TIMEOUT_MINUTES = 5;

  private static final Logger log =
      LoggerFactory.getLogger(BedrockService.class);

  private static final Pattern LOCATION_NAME_PATTERN =
      Pattern.compile(
          ".*<name>(.*?)<\\/name>.*",
          Pattern.DOTALL
      );
  
  private static final Pattern REASONING_PATTERN =
      Pattern.compile(
          "<reasoning\\b[^>]*>(.*?)</reasoning\\s*>",
          Pattern.DOTALL | Pattern.CASE_INSENSITIVE
      );

  @Autowired
  private AppProperties properties;
  
  @Autowired
  private ChatPromptService chatPromptService;
  
  @Autowired
  private MapItPromptService mapItPromptService;

  /**
   * @param sessionId The conversation's ID, as the browser holds it. Only
   *          echoed back and logged: the harness is not asked to remember
   *          anything under it (see below).
   * @param history The conversation so far, oldest first, not including
   *          inputText.
   */
  public Message prompt(
      String sessionId,
      List<HistoryMessage> history,
      String inputText
  ) throws InterruptedException, ExecutionException, TimeoutException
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

    List<HarnessMessage> messages = HarnessHistory.toHarnessMessages(history, inputText);

    log.info(
        "Invoking chat AgentCore harness for conversation {} in harness session {} with {} message(s)",
        sessionId,
        harnessSessionId,
        messages.size()
    );

    String value = invokeHarness(
        properties.getChatAgentHarnessArn(),
        properties.getChatAgentHarnessEndpoint(),
        harnessSessionId,
        chatPromptService.getPrompt(),
        messages
    );
    
    String reasoning = extractReasoning(value);
    value = stripReasoning(value);

    Matcher matcher =
        LOCATION_NAME_PATTERN.matcher(value);

    boolean locationFound = matcher.find();

    boolean mappable =
        value.toLowerCase().contains("#mapit");

    boolean ambiguous =
        !mappable &&
        (
            (
                locationFound &&
                value.toLowerCase().contains("#ambiguous")
            ) ||
            value.toLowerCase().contains("i found multiple")
        );

    Message message = new Message();
    
    message.setReasoning(reasoning);

    message.setContent(
        value
            .replaceAll("(?i)#mapit", "")
            .replaceAll("(?i)#ambiguous", "")
            .replaceFirst("<name>(.*?)<\\/name>", "")
            .trim()
    );

    /*
     * Echo the conversation's ID, not the per-turn harness session ID.
     */
    message.setSessionId(sessionId);
    message.setMappable(mappable);
    message.setAmbiguous(ambiguous);

    if (locationFound)
    {
      message.setLocation(matcher.group(1));
    }

    return message;
  }
  
  private String extractReasoning(String response)
  {
      Matcher matcher = REASONING_PATTERN.matcher(response);

      if (matcher.find())
      {
          return matcher.group(1).trim();
      }

      return null;
  }

  private String stripReasoning(String response)
  {
      return REASONING_PATTERN
          .matcher(response)
          .replaceAll("")
          .trim();
  }

  public String getLocationSparql(
      History history
  ) throws InterruptedException, ExecutionException, TimeoutException
  {
    String text = history.toText();

    log.info(
        "Invoking SPARQL AgentCore harness {} with text: {}",
        properties.getSparqlAgentHarnessArn(),
        text
    );

    String response = invokeHarness(
        properties.getSparqlAgentHarnessArn(),
        properties.getSparqlAgentHarnessEndpoint(),
        UUID.randomUUID().toString(),
        mapItPromptService.getPrompt(),
        HarnessHistory.toHarnessMessages(List.of(), text)
    );

    /*
     * Retaining the workaround from the old implementation.
     */
    response = response.replace("<REDACTED>", "sparql");

    return stripCodeFence(response);
  }

  private String invokeHarness(
      String harnessArn,
      String endpoint,
      String sessionId,
      String systemPrompt,
      List<HarnessMessage> messages
  ) throws InterruptedException, ExecutionException, TimeoutException
  {
    validateHarnessConfiguration(harnessArn);
    validateSessionId(sessionId);

    InvokeHarnessRequest.Builder requestBuilder =
        InvokeHarnessRequest.builder()
            .harnessArn(harnessArn)
            .runtimeSessionId(sessionId)
            .systemPrompt(HarnessSystemContentBlock.builder().text(systemPrompt).build()
            )
            .messages(messages);

    if (endpoint != null && !endpoint.isBlank())
    {
      requestBuilder.qualifier(endpoint);
    }

    InvokeHarnessRequest request = requestBuilder.build();

    StringBuilder currentMessage = new StringBuilder();
    AtomicReference<String> finalMessage =
        new AtomicReference<>("");

    /*
     * Why each model message in this invocation ended, in order. Only a
     * message that ends with end_turn is used as the answer, so when there is
     * no answer these say why (e.g. max_tokens, max_iterations_exceeded,
     * malformed_tool_use).
     */
    List<String> stopReasons =
        Collections.synchronizedList(new ArrayList<>());
    StringBuilder currentReasoning = new StringBuilder();
    AtomicReference<String> lastDiscardedText =
        new AtomicReference<>("");

    InvokeHarnessResponseHandler handler =
        InvokeHarnessResponseHandler.builder()
            .onResponse(response -> {
              log.info(
                  "Response received from AgentCore harness: {}",
                  response
              );
            })
            .onEventStream(publisher -> {
              publisher.subscribe(event -> {
                log.debug(
                    "AgentCore harness event: {}",
                    event.sdkEventType()
                );

                if (event instanceof HarnessMessageStartEvent)
                {
                  currentMessage.setLength(0);
                  currentReasoning.setLength(0);
                }
                else if (
                    event instanceof HarnessContentBlockDeltaEvent deltaEvent
                )
                {
                  HarnessContentBlockDelta delta =
                      deltaEvent.delta();

                  if (delta != null &&
                      delta.type() ==
                          HarnessContentBlockDelta.Type.TEXT &&
                      delta.text() != null)
                  {
                    currentMessage.append(delta.text());
                  }
                  else if (delta != null &&
                      delta.type() ==
                          HarnessContentBlockDelta.Type.REASONING_CONTENT &&
                      delta.reasoningContent() != null &&
                      delta.reasoningContent().text() != null)
                  {
                    currentReasoning.append(delta.reasoningContent().text());
                  }
                }
                else if (
                    event instanceof HarnessMessageStopEvent stopEvent
                )
                {
                  String stopReason =
                      stopEvent.stopReasonAsString();

                  stopReasons.add(stopReason);

                  log.info(
                      "Harness session {} message {} stopped: {} (text: {} chars, reasoning: {} chars)",
                      sessionId,
                      stopReasons.size(),
                      stopReason,
                      currentMessage.length(),
                      currentReasoning.length()
                  );

                  if ("end_turn".equals(stopReason))
                  {
                    finalMessage.set(
                        currentMessage.toString().trim()
                    );
                  }
                  else if (!currentMessage.toString().isBlank())
                  {
                    lastDiscardedText.set(currentMessage.toString().trim());
                  }

                  currentMessage.setLength(0);
                  currentReasoning.setLength(0);
                }
              });
            })
            .onError(error -> {
              log.error(
                  "Error invoking AgentCore harness",
                  error
              );
            })
            .build();

    try (BedrockAgentCoreAsyncClient client = getClient())
    {
      client.invokeHarness(request, handler)
          .get(
              MAX_TIMEOUT_MINUTES,
              TimeUnit.MINUTES
          );
    }

    String result = finalMessage.get();

    if (result == null || result.isBlank())
    {
      String reasons;

      synchronized (stopReasons)
      {
        reasons = stopReasons.isEmpty() ? "none" : String.join(", ", stopReasons);
      }

      log.warn(
          "Harness session {} returned no final assistant message. Stop reasons: [{}]. Text of the last message that did not end the turn: {}",
          sessionId,
          reasons,
          abbreviate(lastDiscardedText.get(), 2000)
      );

      throw new GenericRestException(
          "AgentCore harness completed without returning a final assistant message (stop reasons: " + reasons + ")."
      );
    }

    return result;
  }

  private static String abbreviate(String text, int max)
  {
    if (text == null || text.isEmpty())
    {
      return "(none)";
    }

    return text.length() <= max ? text : text.substring(0, max) + "... (" + text.length() + " chars)";
  }

  private void appendTextDelta(
      StringBuilder content,
      HarnessContentBlockDeltaEvent event
  )
  {
    HarnessContentBlockDelta delta =
        event.delta();

    if (delta == null)
    {
      return;
    }

    String text = delta.text();

    if (text != null)
    {
      content.append(text);
    }
  }

  private boolean isValidSessionId(String sessionId)
  {
    return sessionId != null &&
        sessionId.length() >= 33 &&
        sessionId.length() <= 100 &&
        sessionId.matches(
            "[a-zA-Z0-9][a-zA-Z0-9-_]*"
        );
  }

  private void validateHarnessConfiguration(
      String harnessArn
  )
  {
    if (harnessArn == null || harnessArn.isBlank())
    {
      throw new GenericRestException(
          "The Bedrock AgentCore harness ARN must be configured before invocation."
      );
    }
  }

  private void validateSessionId(
      String sessionId
  )
  {
    if (!isValidSessionId(sessionId))
    {
      throw new GenericRestException(
          "The AgentCore harness session ID must contain between " +
          "33 and 100 characters and may contain only letters, " +
          "numbers, hyphens and underscores."
      );
    }
  }

  private String stripCodeFence(
      String response
  )
  {
    String text = response.trim();

    if (text.startsWith("```"))
    {
      text = text.replaceFirst(
          "^```(?:sparql|sql)?\\s*",
          ""
      );

      text = text.replaceFirst(
          "\\s*```$",
          ""
      );

      text = text.trim();
    }

    return text;
  }

  private BedrockAgentCoreAsyncClient getClient()
  {
    Duration timeout =
        Duration.ofMinutes(MAX_TIMEOUT_MINUTES);

    return BedrockAgentCoreAsyncClient.builder()
        .region(properties.getBedrockRegion())
        .credentialsProvider(
            properties.getCredentialsProvider()
        )
        .httpClientBuilder(
            NettyNioAsyncHttpClient.builder()
                .readTimeout(timeout)
        )
        .overrideConfiguration(configuration -> {
          configuration.apiCallTimeout(timeout);
          configuration.apiCallAttemptTimeout(timeout);
        })
        .build();
  }
}