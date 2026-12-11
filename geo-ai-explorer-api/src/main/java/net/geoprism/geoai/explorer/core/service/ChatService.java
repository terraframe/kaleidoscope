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
package net.geoprism.geoai.explorer.core.service;

import java.time.Duration;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import dev.failsafe.Failsafe;
import dev.failsafe.RetryPolicy;
import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.model.HistoryMessage;
import net.geoprism.geoai.explorer.core.model.Message;

@Service
public class ChatService
{
  private static class UnableToAssistResponseException extends RuntimeException
  {
    private static final long serialVersionUID = -1972800538349812370L;

    private final Message     messageResponse;

    private UnableToAssistResponseException(Message messageResponse)
    {
      super("Chat agent returned unable-to-assist response.");
      this.messageResponse = messageResponse;
    }

    public Message getMessageResponse()
    {
      return messageResponse;
    }
  }

  private static final Logger log = LoggerFactory.getLogger(ChatService.class);

  static final String         UNGROUNDED_NUMBERS_NOTE = "(Note from the system: your previous answer was flagged as having made-up numbers and was thus rejected. Remember that all your answers, especially numbers, must be grounded in concrete data.)";

  @Autowired
  private BedrockService      bedrock;

  public Message prompt(String sessionId, List<HistoryMessage> history, String inputText)
  {
    RetryPolicy<Message> retryPolicy = RetryPolicy.<Message> builder() //
        .handle(Exception.class) //
        .withMaxAttempts(3) //
        .withDelay(Duration.ofMillis(250)) //
        .onFailedAttempt(event -> {
          Throwable failure = event.getLastException();

          if (failure instanceof UnableToAssistResponseException)
          {
            log.warn("Chat prompt attempt {} returned an unable-to-assist response. Retrying.", event.getAttemptCount());
          }
          else if (failure instanceof LeakedToolCallException leaked)
          {
            log.warn("Chat prompt attempt {} returned a tool call as text instead of an answer. Retrying. Reply: {}", event.getAttemptCount(), abbreviate(leaked.getContent()));
          }
          else if (failure instanceof UngroundedNumbersException ungrounded)
          {
            log.warn("Chat prompt attempt {} answered without running a tool, with numbers that have no source {}. Retrying. Reply: {}", event.getAttemptCount(), ungrounded.getNumbers(), abbreviate(ungrounded.getContent()));
          }
          else
          {
            log.warn("Chat prompt attempt {} failed with exception.", event.getAttemptCount(), failure);
          }
        })
        .build();

    try
    {
      return Failsafe.with(retryPolicy).get(context -> {
        Message message = this.bedrock.prompt(sessionId, history, retryInput(inputText, context.getLastException()));

        if (isUnableToAssistResponse(message))
        {
          throw new UnableToAssistResponseException(message);
        }

        if (message != null && LeakedToolCall.isLeakedToolCall(message.getContent()))
        {
          throw new LeakedToolCallException(message.getContent());
        }

        return message;
      });
    }
    catch (UnableToAssistResponseException e)
    {
      log.error("Chat agent returned unable-to-assist response after retries.");

      return e.getMessageResponse();
    }
    catch (LeakedToolCallException e)
    {
      log.error("Chat agent returned a tool call as text after retries.");

      throw new GenericRestException("The chat agent was unable to generate a response. Please try sending your message again.", e);
    }
    catch (UngroundedNumbersException e)
    {
      log.error("Chat agent answered with numbers that have no source after retries: {}", e.getNumbers());

      throw new GenericRestException("The chat agent was unable to generate a response. Please try sending your message again.", e);
    }
    catch (Exception e)
    {
      log.error("Error invoking a remote service after retries: ", e);

      throw new GenericRestException("The chat agent was unable to generate a response. If your chat history is not relevant to the current request, you can try clearing your chat history and sending your message again.", e);
    }
  }

  /**
   * The user's message for the next attempt. An answer with invented numbers
   * tends to come back the same when the turn is simply sent again, so the
   * retry tells the model why the last one was rejected. The note is only sent
   * to the model: the history keeps the user's own message.
   */
  static String retryInput(String inputText, Throwable lastFailure)
  {
    if (lastFailure instanceof UngroundedNumbersException)
    {
      return inputText + "\n\n" + UNGROUNDED_NUMBERS_NOTE;
    }

    return inputText;
  }

  public Message assistant(String sessionId, List<HistoryMessage> history, String inputText)
  {
    return assistant(sessionId, history, inputText, null, null);
  }

  /**
   * @param templateId The id of the report template the user has selected, or
   *          null if none is selected.
   * @param projectId The id of the project the user has selected, or null if
   *          none is selected.
   */
  public Message assistant(String sessionId, List<HistoryMessage> history, String inputText, String templateId, Long projectId)
  {
    RetryPolicy<Message> retryPolicy = RetryPolicy.<Message> builder() //
        .handle(Exception.class) //
        .withMaxAttempts(3) //
        .withDelay(Duration.ofMillis(250)) //
        .onFailedAttempt(event -> {
          Throwable failure = event.getLastException();

          if (failure instanceof UnableToAssistResponseException)
          {
            log.warn("Chat prompt attempt {} returned an unable-to-assist response. Retrying.", event.getAttemptCount());
          }
          else
          {
            log.warn("Chat prompt attempt {} failed with exception.", event.getAttemptCount(), failure);
          }
        })
        .build();
    try
    {
      return Failsafe.with(retryPolicy).get(() -> {
        Message message = this.bedrock.assistant(sessionId, history, inputText, templateId, projectId);

        if (isUnableToAssistResponse(message))
        {
          throw new UnableToAssistResponseException(message);
        }

        return message;
      });
    }
    catch (UnableToAssistResponseException e)
    {
      log.error("Chat agent returned unable-to-assist response after retries.");

      return e.getMessageResponse();
    }
    catch (Exception e)
    {
      log.error("Error invoking a remote service after retries: ", e);

      throw new GenericRestException("The chat agent was unable to generate a response. If your chat history is not relevant to the current request, you can try clearing your chat history and sending your message again.", e);
    }
  }

  private static String abbreviate(String text)
  {
    if (text == null || text.length() <= 500)
    {
      return text;
    }

    return text.substring(0, 500) + "...";
  }

  private boolean isUnableToAssistResponse(Message message)
  {
    return message != null && message.getContent() != null && message.getContent().toLowerCase().contains("i am unable to assist");
  }

}
