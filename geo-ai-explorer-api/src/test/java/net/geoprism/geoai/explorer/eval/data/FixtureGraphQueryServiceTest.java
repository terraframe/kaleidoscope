package net.geoprism.geoai.explorer.eval.data;

import org.apache.jena.query.QueryCancelledException;

import static org.junit.jupiter.api.Assertions.assertThrows;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;

import net.geoprism.geoai.explorer.core.config.AppProperties;
import net.geoprism.geoai.explorer.core.model.NameResolutionResult;
import net.geoprism.geoai.explorer.core.service.search.BasicSearchService;

/**
 * Checks the in-memory graph behaves like the remote Jena server for the
 * queries the chat agent's tools send: named-graph FROM clauses, numeric
 * aggregates and text:query name resolution.
 */
public class FixtureGraphQueryServiceTest
{
  public static final String       SAMPLE = "llm-eval/sample/sample.trig";

  private static FixtureGraphQueryService graph;

  private static BasicSearchService      search;

  @BeforeAll
  public static void setUp()
  {
    AppProperties properties = sampleProperties();

    graph = new FixtureGraphQueryService(() -> FixtureDataset.fromClasspath(SAMPLE));
    ReflectionTestUtils.setField(graph, "properties", properties);

    search = new BasicSearchService();
    ReflectionTestUtils.setField(search, "graph", graph);
    ReflectionTestUtils.setField(search, "properties", properties);
  }

  public static AppProperties sampleProperties()
  {
    AppProperties properties = new AppProperties();
    ReflectionTestUtils.setField(properties, "env", new MockEnvironment());
    return properties;
  }

  @Test
  public void selectHonoursFromNamedGraph()
  {
    List<Map<String, Object>> rows = graph.select("""
        PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
        PREFIX obj: <https://spn.geoprism.net#>
        SELECT (SUM(?pop) AS ?total)
        FROM <https://spn.geoprism.net/spn>
        WHERE {
          SELECT DISTINCT ?structure ?pop WHERE {
            ?area rdf:type obj:ProjectArea ; obj:GeoObject-code "1" .
            ?structure obj:LocatedIn ?area ; obj:Structure-pop2pmu65 ?pop .
          }
        }
        """);

    assertEquals(1, rows.size());
    assertEquals(0, new BigDecimal("60").compareTo(new BigDecimal(rows.get(0).get("total").toString())));
  }

  @Test
  public void selectWithoutFromSeesNothingInDefaultGraph()
  {
    List<Map<String, Object>> rows = graph.select("""
        PREFIX obj: <https://spn.geoprism.net#>
        SELECT ?s WHERE { ?s a obj:Structure }
        """);

    assertTrue(rows.isEmpty(), "Production data lives in a named graph, so the default graph must stay empty");
  }

  @Test
  public void selectReturnsGeometryAsText()
  {
    // Selecting ?wkt used to crash the query tool: the geometry parsed to an
    // object Jackson can't serialize.
    List<Map<String, Object>> rows = graph.select("""
        PREFIX geo: <http://www.opengis.net/ont/geosparql#>
        SELECT ?wkt FROM <https://spn.geoprism.net/spn> WHERE { ?g geo:asWKT ?wkt }""");

    assertEquals(1, rows.size());
    assertEquals("POINT(-121.9 37.3)", rows.get(0).get("wkt"));
    assertFalse(tools.jackson.databind.json.JsonMapper.shared().writeValueAsString(rows).isEmpty());
  }

  @Test
  public void connectionsCanBeOpenedRepeatedly()
  {
    for (int i = 0; i < 3; i++)
    {
      assertFalse(graph.select("SELECT ?s FROM <https://spn.geoprism.net/spn> WHERE { ?s ?p ?o } LIMIT 1").isEmpty());
    }
  }

  @Test
  public void nameResolutionRanksBestMatchFirst()
  {
    List<NameResolutionResult> results = search.nameResolution("Upper Guadalupe River");

    assertFalse(results.isEmpty());
    assertEquals("1", results.get(0).getCode());
    assertEquals("ProjectArea", results.get(0).getType());
  }

  @Test
  public void nameResolutionMarksExactMatchesAndPutsThemFirst()
  {
    // "upper guadalupe river" matches the study area exactly and the creek on shared words
    List<NameResolutionResult> results = search.nameResolution("upper  GUADALUPE river");

    assertTrue(results.get(0).isExactMatch());
    assertEquals("ProjectArea", results.get(0).getType());
    assertTrue(results.stream().skip(1).noneMatch(NameResolutionResult::isExactMatch));
  }

  @Test
  public void nameResolutionFiltersByType()
  {
    List<NameResolutionResult> results = search.nameResolution("guadalupe", "ProjectArea");

    assertEquals(1, results.size());
    assertEquals("ProjectArea", results.get(0).getType());
  }

  @Test
  public void nameResolutionIgnoresATypeThatMatchesNothing()
  {
    // A wrong type mustn't turn into "not found"
    assertEquals(search.nameResolution("guadalupe").size(), search.nameResolution("guadalupe", "Volcano").size());
    assertEquals(search.nameResolution("guadalupe").size(), search.nameResolution("guadalupe", "not a type!").size());
  }


  @Test
  public void nameResolutionMatchesPartialNames()
  {
    List<NameResolutionResult> results = search.nameResolution("guadalupe");

    assertEquals(2, results.size());
  }

  @Test
  public void nameResolutionReturnsNothingForUnknownNames()
  {
    assertTrue(search.nameResolution("Mississippi").isEmpty());
  }

  @Test
  public void runawayQueryIsCancelled()
  {
    FixtureGraphQueryService service = new FixtureGraphQueryService(() -> FixtureDataset.fromClasspath(SAMPLE), 200);

    // A four-way cross join of every triple: far too many rows to finish.
    String crossJoin = "SELECT (COUNT(*) AS ?n) FROM <" + FixtureDataset.DEFAULT_GRAPH + "> WHERE { ?a ?b ?c . ?d ?e ?f . ?g ?h ?i . ?j ?k ?l . ?m ?n2 ?o }";

    long start = System.currentTimeMillis();

    assertThrows(QueryCancelledException.class, () -> service.select(crossJoin));
    assertTrue(System.currentTimeMillis() - start < 30_000, "cancelled promptly");
  }
}
