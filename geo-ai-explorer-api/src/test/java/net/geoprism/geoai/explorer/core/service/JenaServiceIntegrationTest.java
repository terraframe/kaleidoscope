/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import java.util.List;
import java.util.Map;

import org.junit.Assert;
import org.junit.Ignore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import net.geoprism.geoai.explorer.core.config.TestConfiguration;
import net.geoprism.geoai.explorer.core.model.Location;

@ExtendWith(SpringExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestConfiguration.class)
@AutoConfigureMockMvc
public class JenaServiceIntegrationTest
{

  @Autowired
  private GraphQueryService service;

  // write test cases here
  @Test
  public void testSelect()
  {
    String statement = """
        PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
        PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
        PREFIX obj: <https://spn.geoprism.net#>

        SELECT DISTINCT ?structure ?pop2pmu65
        FROM <https://spn.geoprism.net/spn>          
        WHERE {
          ?scenario rdf:type obj:FloodScenario .
          ?scenario obj:GeoObject-code "1" .
          ?scenario obj:HasFloodRisk ?landParcel .
          ?landParcel rdf:type obj:LandParcel .
          ?structure obj:LocatedIn ?landParcel .
          ?structure obj:Structure-pop2pmu65 ?pop2pmu65 .
        }
        LIMIT 10
      """;

    List<Map<String, Object>> results = this.service.select(statement);

    Assert.assertTrue(results.size() > 0);

  }
}