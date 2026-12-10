/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class LeakedToolCallTest
{
  @Test
  public void sparqlToolCallIsDetected()
  {
    // As seen in the chat UI.
    assertTrue(LeakedToolCall.isLeakedToolCall("{\"sparql\":\"PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>\\nSELECT ?scenarioCode WHERE {\\n ?scenario rdf:type obj:FloodScenario .\\n}\\nGROUP BY ?scenarioCode\"}"));
  }

  @Test
  public void nameResolutionToolCallIsDetected()
  {
    assertTrue(LeakedToolCall.isLeakedToolCall("{\"name\": \"Reach 25\"}"));
  }

  @Test
  public void anyWholeJsonObjectIsDetected()
  {
    assertTrue(LeakedToolCall.isLeakedToolCall("  {\"query\": \"SELECT * WHERE { ?s ?p ?o }\"}\n"));
  }

  @Test
  public void fencedToolCallIsDetected()
  {
    assertTrue(LeakedToolCall.isLeakedToolCall("```json\n{\"sparql\": \"SELECT * WHERE { ?s ?p ?o }\"}\n```"));
  }

  @Test
  public void truncatedToolCallIsDetected()
  {
    assertTrue(LeakedToolCall.isLeakedToolCall("{\"sparql\":\"PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>\\nSELECT ?scen"));
  }

  @Test
  public void bareSparqlQueryIsRecognized()
  {
    assertTrue(LeakedToolCall.isBareSparql("PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>\nSELECT ?s\nFROM <GRAPH>\nWHERE {\n  ?s rdf:type ?t .\n}"));
    assertTrue(LeakedToolCall.isBareSparql("select ?s where { ?s ?p ?o }"));
    assertTrue(LeakedToolCall.isBareSparql("```sparql\nSELECT ?s WHERE { ?s ?p ?o }\n```"));
  }

  @Test
  public void aBareQueryAnswerIsNotALeakByItself()
  {
    // The user may have asked for the query: only the response format can
    // tell, so isLeakedToolCall leaves bare queries alone.
    assertFalse(LeakedToolCall.isLeakedToolCall("```sparql\nSELECT ?s WHERE { ?s ?p ?o }\n```"));
  }

  @Test
  public void bareSparqlQueryEscapedAsAJsonStringIsRecognized()
  {
    // As seen in an eval run (capability/land-use): the map statement, with
    // literal \n escapes, as the whole reply.
    assertTrue(LeakedToolCall.isBareSparql("PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>\\nPREFIX obj: <https://spn.geoprism.net#>\\nSELECT DISTINCT ?uri ?type ?code ?label ?wkt ?landUse\\nFROM <GRAPH>\\nWHERE {\\n  ?uri rdf:type obj:LandParcel .\\n}"));
  }

  @Test
  public void answersThatMentionAQueryAreNotDetected()
  {
    assertFalse(LeakedToolCall.isBareSparql("I ran this query:\n\nPREFIX obj: <https://spn.geoprism.net#>\nSELECT ?s WHERE { ?s ?p ?o }\n\nIt returned 3 rows."));
    assertFalse(LeakedToolCall.isBareSparql("Select the study area you mean from the list below."));
    assertFalse(LeakedToolCall.isBareSparql("Prefix codes such as RES1 mean residential structures."));
  }

  @Test
  public void normalAnswersAreNotDetected()
  {
    assertFalse(LeakedToolCall.isLeakedToolCall(null));
    assertFalse(LeakedToolCall.isLeakedToolCall(""));
    assertFalse(LeakedToolCall.isLeakedToolCall("**Financial impact** for each flood scenario:\n\n| Scenario | Value |\n| --- | --- |\n| No mitigation | $3,971,732,216.82 |"));
    assertFalse(LeakedToolCall.isLeakedToolCall("The query I ran was {\"sparql\": \"SELECT ...\"} and it returned 3 rows."));
    assertFalse(LeakedToolCall.isLeakedToolCall("{ this is not json and not a tool call"));
  }
}
