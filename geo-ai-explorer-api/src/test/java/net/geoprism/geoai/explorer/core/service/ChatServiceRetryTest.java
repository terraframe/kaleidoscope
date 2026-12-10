package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import net.geoprism.geoai.explorer.core.model.Message;

@ExtendWith(MockitoExtension.class)
public class ChatServiceRetryTest
{
  private static final String QUESTION = "break the financial impact down by type of structure";

  @Mock
  private BedrockService      bedrock;

  @InjectMocks
  private ChatService         chat;

  @Test
  public void retryAfterInventedNumbersTellsTheModelWhy() throws Exception
  {
    Message answer = new Message();
    answer.setContent("Residential: $213,929,873.63");

    when(bedrock.prompt(anyString(), any(), anyString())) //
        .thenThrow(new UngroundedNumbersException("$312,874,532.40", List.of("312,874,532.40"))) //
        .thenReturn(answer);

    assertSame(answer, chat.prompt("session", List.of(), QUESTION));

    ArgumentCaptor<String> inputs = ArgumentCaptor.forClass(String.class);
    verify(bedrock, times(2)).prompt(anyString(), any(), inputs.capture());

    assertEquals(QUESTION, inputs.getAllValues().get(0));
    assertEquals(QUESTION + "\n\n" + ChatService.UNGROUNDED_NUMBERS_NOTE, inputs.getAllValues().get(1));
  }

  @Test
  public void otherRetriesSendTheMessageUnchanged() throws Exception
  {
    Message answer = new Message();
    answer.setContent("There are 2,341 structures.");

    when(bedrock.prompt(anyString(), any(), anyString())) //
        .thenThrow(new RuntimeException("harness failed")) //
        .thenReturn(answer);

    assertSame(answer, chat.prompt("session", List.of(), QUESTION));

    ArgumentCaptor<String> inputs = ArgumentCaptor.forClass(String.class);
    verify(bedrock, times(2)).prompt(anyString(), any(), inputs.capture());

    assertEquals(List.of(QUESTION, QUESTION), inputs.getAllValues());
  }
}
