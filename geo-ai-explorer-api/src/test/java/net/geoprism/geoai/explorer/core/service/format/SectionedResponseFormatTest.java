package net.geoprism.geoai.explorer.core.service.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.geoprism.geoai.explorer.core.model.PromptResponse;
import net.geoprism.geoai.explorer.core.service.LeakedToolCallException;
import net.geoprism.geoai.explorer.core.service.MapStatementValidator;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessBedrockModelConfig;

/**
 * The sample responses are real gpt-oss-120b output from December 2026 tests,
 * with mock data.
 */
public class SectionedResponseFormatTest
{
  private static final String GRAPH = "https://localhost:4200/lpg/graph_801104/0";

  private static final String SA1   = "https://localhost:4200/lpg#StudyArea-SA1";

  private static LocationHandles handles()
  {
    LocationHandles handles = new LocationHandles(GRAPH);
    handles.shorten("[{\"uri\":\"" + SA1 + "\"}]");
    handles.shorten("[{\"s\":\"https://localhost:4200/lpg#Structure-0\"},{\"s\":\"https://localhost:4200/lpg#Structure-1\"},{\"s\":\"https://localhost:4200/lpg#Structure-2\"}]");
    return handles;
  }

  private static PromptResponse parse(String raw)
  {
    return new SectionedResponseFormat().parse(raw, handles());
  }

  @Test
  public void testParseMapResponse()
  {
    PromptResponse response = parse("""
        ### ANSWER
        The following structures are located in **Study Area 1**:

        | Code | Label |
        |------|-------|
        | (none) | [House 0](loc:2) |
        | (none) | [House 1](loc:3) |
        | (none) | [House 2](loc:4) |

        These can be displayed on a map.

        ### AMBIGUOUS
        false

        ### LOCATION
        none

        ### MAP_STATEMENT
        SELECT ?uri ?type ?code ?label ?wkt WHERE {
          GRAPH <GRAPH> {
            ?uri a obj:Structure ;
                 obj:LocatedIn loc:1 ;
                 obj:Structure-code ?code ;
                 rdfs:label ?label .
            BIND (obj:Structure AS ?type)
            OPTIONAL { ?uri obj:wkt ?wkt }
          }
        }
        """);

    assertFalse(response.getAmbiguous());
    assertNull(response.getLocation());
    assertTrue(response.getText().startsWith("The following structures are located in **Study Area 1**:"));
    assertTrue(response.getText().contains("[House 0](https://localhost:4200/lpg#Structure-0)"));
    assertTrue(response.getText().endsWith("These can be displayed on a map."));
    assertFalse(response.getText().contains("loc:"));
    assertTrue(response.getMapStatement().contains("GRAPH <" + GRAPH + ">"));
    assertTrue(response.getMapStatement().contains("obj:LocatedIn <" + SA1 + ">"));
  }

  @Test
  public void testParseMapDescription()
  {
    PromptResponse response = parse("""
        ### ANSWER
        The combo plan protects 765 structures.
        ### AMBIGUOUS
        false
        ### LOCATION
        none
        ### MAP_STATEMENT
        SELECT ?uri ?wkt FROM <GRAPH> WHERE { ?uri obj:LocatedIn loc:1 . }
        ### MAP_DESCRIPTION
        Structures at risk under the **No Mitigation** scenario but not the [Combo Plan](loc:1), code `CEMVK_RR_03`.
        """);

    assertEquals("Structures at risk under the No Mitigation scenario but not the Combo Plan, code CEMVK_RR_03.", response.getMapDescription());
    assertFalse(response.getMapStatement().contains("MAP_DESCRIPTION"), response.getMapStatement());
    assertFalse(response.getMapStatement().contains("Structures at risk"), response.getMapStatement());
  }

  @Test
  public void testParseMapDescriptionNoneOrMissing()
  {
    PromptResponse none = parse("""
        ### ANSWER
        Hello.
        ### AMBIGUOUS
        false
        ### LOCATION
        none
        ### MAP_STATEMENT
        none
        ### MAP_DESCRIPTION
        none
        """);

    assertNull(none.getMapDescription());

    PromptResponse missing = parse("""
        ### ANSWER
        Hello.
        ### AMBIGUOUS
        false
        ### LOCATION
        none
        ### MAP_STATEMENT
        none
        """);

    assertNull(missing.getMapDescription());
  }

  @Test
  public void testExpandedMapStatementPassesValidation()
  {
    PromptResponse response = parse("""
        ### ANSWER
        There are three structures in [Study Area 1](loc:1).
        ### AMBIGUOUS
        false
        ### LOCATION
        none
        ### MAP_STATEMENT
        ```sparql
        PREFIX obj: <https://localhost:4200/lpg#>
        PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
        SELECT DISTINCT ?uri ?type ?code ?label ?wkt WHERE {
          GRAPH <GRAPH> {
            ?uri obj:LocatedIn loc:1 ; rdfs:label ?label ; obj:Structure-code ?code .
            BIND("Structure" AS ?type)
            OPTIONAL { ?uri obj:wkt ?wkt }
          }
        }
        ```
        """);

    assertNotNull(MapStatementValidator.validate(response.getMapStatement()));
  }

  @Test
  public void testParseDropsLeakedReasoning()
  {
    // Real output through the AgentCore harness: reasoning leaked, ending on the header's line
    PromptResponse response = parse("""
        We got a result: code 2012X, label something, type Structure, uri loc:1. Good. So handle is loc:1.

        Now we have geometry from earlier query: POINT (-122.03 37.22). We'll answer with that geometry, and include link to structure.

        Answer: The WKT geometry of the structure is POINT (-122.03 37.22). Provide link: [Structure 2012X](loc:1).

        MapIt false, ambiguous false, mapStatement none.

        Now produce final response.### ANSWER
        The WKT geometry of **[Structure 2012X](loc:1)** is:

        ```
        POINT (-122.03 37.22)
        ```

        ### AMBIGUOUS
        false

        ### LOCATION
        none

        ### MAP_STATEMENT
        none""");

    assertEquals("The WKT geometry of **[Structure 2012X](" + SA1 + ")** is:\n\n```\nPOINT (-122.03 37.22)\n```", response.getText());
    assertNull(response.getMapStatement());
  }

  @Test
  public void testParseNonMapResponse()
  {
    PromptResponse response = parse("""
        ### ANSWER
        There are **1,234** structures located in **[Study Area 1](loc:1)**.

        ### AMBIGUOUS
        false

        ### LOCATION
        none

        ### MAP_STATEMENT
        none""");

    assertEquals("There are **1,234** structures located in **[Study Area 1](" + SA1 + ")**.", response.getText());
    assertFalse(response.getAmbiguous());
    assertNull(response.getLocation());
    assertNull(response.getMapStatement());
  }

  @Test
  public void testParseBracketThenLabelLinks()
  {
    PromptResponse response = parse("""
        ### ANSWER
        The residential structures located in the **Riverside** study area are:

        - [loc:2] House 0
        - [loc:3] House 1
        ### AMBIGUOUS
        false
        ### LOCATION
        none
        ### MAP_STATEMENT
        none
        """);

    assertTrue(response.getText().contains("- [House 0](https://localhost:4200/lpg#Structure-0)"));
    assertTrue(response.getText().contains("- [House 1](https://localhost:4200/lpg#Structure-1)"));
  }

  @Test
  public void testParseMissingAnswerHeader()
  {
    PromptResponse response = parse("""
        Here are the structures located in **Study Area 1**: [House 0](loc:2).

        ### AMBIGUOUS
        false
        ### LOCATION
        none
        ### MAP_STATEMENT
        SELECT ?uri ?wkt WHERE { GRAPH <GRAPH> { ?uri ?p loc:1 OPTIONAL { ?uri obj:wkt ?wkt } } }
        """);

    assertEquals("Here are the structures located in **Study Area 1**: [House 0](https://localhost:4200/lpg#Structure-0).", response.getText());
    assertNotNull(response.getMapStatement());
  }

  @Test
  public void testParseNoHeaders()
  {
    PromptResponse response = parse("The Riverside study area contains three residential structures: House 0, House 1, and House 2.");

    assertEquals("The Riverside study area contains three residential structures: House 0, House 1, and House 2.", response.getText());
    assertFalse(response.getAmbiguous());
    assertNull(response.getLocation());
    assertNull(response.getMapStatement());
  }

  @Test
  public void testParseBareQueryWithoutHeadersIsALeakedToolCall()
  {
    // As seen in an eval run (capability/land-use): the map statement, with
    // literal \n escapes, as the whole reply.
    assertThrows(LeakedToolCallException.class, () -> parse("PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>\\nSELECT DISTINCT ?uri ?wkt\\nFROM <GRAPH>\\nWHERE {\\n  ?uri rdf:type obj:LandParcel .\\n}"));
  }

  @Test
  public void testParseRequestedQueryInTheAnswer()
  {
    // "What's the SPARQL query for that?": a query is a valid answer when it
    // comes in the ANSWER section.
    PromptResponse response = parse("""
        ### ANSWER
        ```sparql
        SELECT (COUNT(DISTINCT ?structure) AS ?count)
        FROM <GRAPH>
        WHERE { ?scenario obj:HasFloodRisk ?structure . }
        ```
        ### AMBIGUOUS
        false
        ### LOCATION
        none
        ### MAP_STATEMENT
        none
        """);

    assertTrue(response.getText().contains("SELECT (COUNT(DISTINCT ?structure) AS ?count)"), response.getText());
    assertFalse(response.getAmbiguous());
  }

  @Test
  public void testParseTolerantHeaders()
  {
    PromptResponse response = parse("""
        ## Answer:
        Which **Riverside** do you mean? [Riverside A](loc:1) or [Riverside B](loc:2)?
        ## Ambiguous
        True.
        ## **Location**
        Riverside
        ## mapStatement
        none
        """);

    assertTrue(response.getText().startsWith("Which **Riverside** do you mean?"));
    assertTrue(response.getAmbiguous());
    assertEquals("Riverside", response.getLocation());
    assertNull(response.getMapStatement());
  }

  @Test
  public void testParseJsonFallback()
  {
    PromptResponse response = parse("{\"text\":\"There are [3 structures](loc:1).\",\"ambiguous\":false}");

    assertEquals("There are [3 structures](" + SA1 + ").", response.getText());
  }

  @Test
  public void testModelConfigHasNoStructuredOutput()
  {
    HarnessBedrockModelConfig config = new SectionedResponseFormat().modelConfig("openai.gpt-oss-120b-1:0");

    assertEquals("openai.gpt-oss-120b-1:0", config.modelId());
    assertEquals(0f, config.temperature());
    assertEquals(4096, config.maxTokens());
    assertNull(config.additionalParams());
  }

  @Test
  public void testResolverPicksFormatFromModel()
  {
    assertEquals(SectionedResponseFormat.NAME, ResponseFormatResolver.forModel("openai.gpt-oss-120b-1:0"));
    assertEquals(SectionedResponseFormat.NAME, ResponseFormatResolver.forModel("openai.gpt-oss-20b"));
    assertEquals(StructuredJsonResponseFormat.NAME, ResponseFormatResolver.forModel("us.openai.gpt-6.1-sol"));
    assertEquals(StructuredJsonResponseFormat.NAME, ResponseFormatResolver.forModel("us.openai.gpt-5.6-terra"));
  }
}
