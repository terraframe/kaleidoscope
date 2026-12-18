/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.eval.section;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.transaction.annotation.Transactional;

import net.geoprism.geoai.explorer.core.config.TestConfiguration;
import net.geoprism.geoai.explorer.core.service.FactService;
import net.geoprism.geoai.explorer.core.service.ProjectService;
import net.geoprism.geoai.explorer.core.service.ToolService;
import net.geoprism.geoai.explorer.eval.section.FactFixtures.Seeded;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The fact fixtures, once seeded, are what the section writer's own tools
 * return: get_fact gives a fixture fact's text and statements, and list_facts
 * lists the fixture's facts under its project. Runs against the in-memory H2
 * database and rolls back.
 */
@ExtendWith(SpringExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestConfiguration.class)
@AutoConfigureMockMvc
@Transactional
public class FactFixturesSeedTest
{
  @Autowired
  private ProjectService projects;

  @Autowired
  private FactService    facts;

  @Autowired
  private ToolService    tools;

  @Test
  public void seededFactsAreWhatTheWritersToolsReturn()
  {
    Map<String, Seeded> seeded = FactFixtures.seed(FactFixtures.loadAll(), projects, facts);

    Seeded fixture = seeded.get("upper-guadalupe");
    Long id = fixture.ids(List.of("population-at-risk")).get(0);

    ObjectNode args = JsonMapper.shared().createObjectNode();
    args.put(ToolService.FACT_PARAM, id);

    JsonNode fact = JsonMapper.shared().readTree(tools.execute(ToolService.GET_FACTS_TOOL, args).getText());

    assertEquals("Population at risk by flood scenario", fact.get("name").asString());
    assertTrue(fact.get("text").asString().contains("2,563 people are at risk during the day"));
    assertTrue(fact.get("statements").asString().startsWith("["), "statements are stored as a JSON array, as the application stores them");

    args = JsonMapper.shared().createObjectNode();
    args.put(ToolService.PROJECT_PARAM, fixture.projectId());

    JsonNode listed = JsonMapper.shared().readTree(tools.execute(ToolService.LIST_FACTS_TOOL, args).getText());

    assertEquals(fixture.fixture().facts().size(), listed.size());
  }
}
