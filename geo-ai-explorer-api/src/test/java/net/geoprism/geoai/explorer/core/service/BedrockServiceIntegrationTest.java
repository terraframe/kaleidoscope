/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;

import org.junit.Assert;
import org.junit.Ignore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import net.geoprism.geoai.explorer.core.config.TestConfiguration;
import net.geoprism.geoai.explorer.core.model.History;
import net.geoprism.geoai.explorer.core.model.HistoryMessage;
import net.geoprism.geoai.explorer.core.model.HistoryMessageType;
import net.geoprism.geoai.explorer.core.model.Message;

@ExtendWith(SpringExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestConfiguration.class)
@AutoConfigureMockMvc
public class BedrockServiceIntegrationTest
{

  @Autowired
  private BedrockService service;

  @Test
  public void testPrompt() throws InterruptedException, ExecutionException, TimeoutException
  {
    String sessionId = UUID.randomUUID().toString();

    // Each turn runs in a fresh harness session, so the conversation is
    // remembered only through the history passed in.
    List<HistoryMessage> history = new ArrayList<>();

    String prompt = "what is the total population impacted if channel reach_25 floods?";
    Message message = service.prompt(sessionId, history, prompt);
    history.add(new HistoryMessage(HistoryMessageType.USER, prompt));
    history.add(new HistoryMessage(HistoryMessageType.AI, message.getContent()));

    Assert.assertTrue(message.getContent().trim().length() > 0);
    Assert.assertTrue(message.getContent(), message.getContent().contains("I found multiple channel"));
    Assert.assertTrue(message.getContent().contains("<location><label>"));
    Assert.assertNotNull(message.getLocation());
    Assert.assertFalse(message.getMappable());
    Assert.assertTrue(message.getAmbiguous());
    Assert.assertEquals(sessionId, message.getSessionId());
    Assert.assertTrue(message.getLocation(), message.getLocation().contains("reach_25"));

    prompt = "CEMVK_RR_03_ONE_25";
    message = service.prompt(sessionId, history, prompt);
    history.add(new HistoryMessage(HistoryMessageType.USER, prompt));
    history.add(new HistoryMessage(HistoryMessageType.AI, message.getContent()));

    Assert.assertTrue(message.getContent().trim().length() > 0);
    Assert.assertTrue(message.getContent(), message.getContent().contains("431,826"));
    Assert.assertFalse(message.getContent(), message.getContent().contains("<location><label>"));
    Assert.assertTrue(message.getMappable());
    Assert.assertEquals(sessionId, message.getSessionId());
    Assert.assertFalse(message.getAmbiguous());

    message = service.prompt(sessionId, history, "what school zones are impacted?");

    Assert.assertTrue(message.getContent().trim().length() > 0);
    Assert.assertTrue(message.getContent(), message.getContent().toUpperCase().contains("SCHOOL DISTRICT"));
    Assert.assertTrue(message.getContent(), message.getContent().contains("<location><label>"));
    Assert.assertTrue(message.getMappable());
    Assert.assertEquals(sessionId, message.getSessionId());
    Assert.assertFalse(message.getAmbiguous());
  }

  @Test
  public void testPromptWithCode() throws InterruptedException, ExecutionException, TimeoutException
  {
    String sessionId = UUID.randomUUID().toString();

    Message message = service.prompt(sessionId, List.of(), "what is the total population impacted if channel reach with code 'CEMVK_RR_03_ONE_25' floods?");

    Assert.assertTrue(message.getContent().trim().length() > 0);
    Assert.assertTrue(message.getContent().contains("431,826"));
    Assert.assertFalse(message.getContent().contains("<location><label>"));
    Assert.assertFalse(message.getContent().contains("<name>"));
    Assert.assertTrue(message.getMappable());
    Assert.assertFalse(message.getAmbiguous());
    Assert.assertEquals(sessionId, message.getSessionId());
  }

  @Test
  @Ignore
  public void testGetLocationsAggregation() throws InterruptedException, ExecutionException, TimeoutException
  {
    History history = new History();
    history.addMessage(new HistoryMessage(HistoryMessageType.USER, "what is the total population impacted if channel reach_25 floods?"));
    history.addMessage(new HistoryMessage(HistoryMessageType.AI,
        "I found multiple channel reaches that match your search. Please specify which one you're interested in:\\n\\n<name>reach_25</name>\\n<location><label>CELRN_CL_ND_MEL_25</label><uri>https://localhost:4200/lpg/graph_801104/0#ChannelReach-CELRN_CL_ND_MEL_25</uri></location>\\n<location><label>CELRN_CR_ND_BL1_25</label><uri>https://localhost:4200/lpg/graph_801104/0#ChannelReach-CELRN_CR_ND_BL1_25</uri></location>\\n<location><label>CELRN_CR_ND_CH1_25</label><uri>https://localhost:4200/lpg/graph_801104/0#ChannelReach-CELRN_CR_ND_CH1_25</uri></location>\\n<location><label>CELRN_CR_ND_COR_25</label><uri>https://localhost:4200/lpg/graph_801104/0#ChannelReach-CELRN_CR_ND_COR_25</uri></location>\\n<location><label>CELRN_CR_ND_OLD_25</label><uri>https://localhost:4200/lpg/graph_801104/0#ChannelReach-CELRN_CR_ND_OLD_25</uri></location>"));
    history.addMessage(new HistoryMessage(HistoryMessageType.USER, "CEMVK_RR_03_ONE_25"));

    String sparql = service.getLocationSparql(history);

    Assert.assertTrue(sparql.contains("CEMVK_RR_03_ONE_25"));
    Assert.assertTrue(sparql.contains("ChannelHasLevee"));
    Assert.assertTrue(sparql.contains("HasFloodZone"));
    Assert.assertTrue(sparql.contains("TractAtRisk"));
    Assert.assertTrue(sparql.contains("hasGeometry"));
    Assert.assertTrue(sparql.contains("?type"));
    Assert.assertTrue(sparql.contains("?code"));
    Assert.assertTrue(sparql.contains("?label"));
    Assert.assertTrue(sparql.contains("?wkt"));
  }

  @Test
  @Ignore
  public void testGetLocations() throws InterruptedException, ExecutionException, TimeoutException
  {
    History history = new History();
    history.addMessage(new HistoryMessage(HistoryMessageType.USER, "what is the total population impacted if channel reach_25 floods?"));
    history.addMessage(new HistoryMessage(HistoryMessageType.AI,
        "I found multiple channel reaches that match your search. Please specify which one you're interested in:\\n\\n<name>reach_25</name>\\n<location><label>CELRN_CL_ND_MEL_25</label><uri>https://localhost:4200/lpg/graph_801104/0#ChannelReach-CELRN_CL_ND_MEL_25</uri></location>\\n<location><label>CELRN_CR_ND_BL1_25</label><uri>https://localhost:4200/lpg/graph_801104/0#ChannelReach-CELRN_CR_ND_BL1_25</uri></location>\\n<location><label>CELRN_CR_ND_CH1_25</label><uri>https://localhost:4200/lpg/graph_801104/0#ChannelReach-CELRN_CR_ND_CH1_25</uri></location>\\n<location><label>CELRN_CR_ND_COR_25</label><uri>https://localhost:4200/lpg/graph_801104/0#ChannelReach-CELRN_CR_ND_COR_25</uri></location>\\n<location><label>CELRN_CR_ND_OLD_25</label><uri>https://localhost:4200/lpg/graph_801104/0#ChannelReach-CELRN_CR_ND_OLD_25</uri></location>"));
    history.addMessage(new HistoryMessage(HistoryMessageType.USER, "CEMVK_RR_03_ONE_25"));
    history.addMessage(new HistoryMessage(HistoryMessageType.AI, "The total population that would be impacted if channel reach CEMVK_RR_03_ONE_25 floods is 431,826 people."));
    history.addMessage(new HistoryMessage(HistoryMessageType.USER, "what school zones are impacted?"));

    String sparql = service.getLocationSparql(history);

    Assert.assertTrue(sparql.contains("CEMVK_RR_03_ONE_25"));
    Assert.assertTrue(sparql.contains("ChannelHasLevee"));
    Assert.assertTrue(sparql.contains("HasFloodZone"));
    Assert.assertTrue(sparql.contains("HasFloodRisk"));
    Assert.assertTrue(sparql.contains("HasSchoolZone"));
    Assert.assertTrue(sparql.contains("hasGeometry"));
    Assert.assertTrue(sparql.contains("?type"));
    Assert.assertTrue(sparql.contains("?code"));
    Assert.assertTrue(sparql.contains("?label"));
    Assert.assertTrue(sparql.contains("?wkt"));
  }

}
