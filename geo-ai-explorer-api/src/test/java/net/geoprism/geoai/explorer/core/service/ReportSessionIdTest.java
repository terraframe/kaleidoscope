package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class ReportSessionIdTest
{
  private static final String VALID = "[a-zA-Z0-9][a-zA-Z0-9-_]{32,99}";

  @Test
  public void testStableAcrossTurns()
  {
    String chatSession = "3f1c2a9e-5b7d-4e8f-9a0b-1c2d3e4f5a6b";

    assertEquals(BedrockService.reportSessionId(chatSession), BedrockService.reportSessionId(chatSession));
  }

  @Test
  public void testDistinctFromChatSession()
  {
    String chatSession = "3f1c2a9e-5b7d-4e8f-9a0b-1c2d3e4f5a6b";

    assertNotEquals(chatSession, BedrockService.reportSessionId(chatSession));
    assertNotEquals(BedrockService.reportSessionId(chatSession), BedrockService.reportSessionId("another-session"));
  }

  @Test
  public void testAlwaysAValidHarnessSessionId()
  {
    assertTrue(BedrockService.reportSessionId("short").matches(VALID));
    assertTrue(BedrockService.reportSessionId("x".repeat(150)).matches(VALID));
    assertTrue(BedrockService.reportSessionId("has spaces & symbols!").matches(VALID));
    assertTrue(BedrockService.reportSessionId(null).matches(VALID));
  }
}
