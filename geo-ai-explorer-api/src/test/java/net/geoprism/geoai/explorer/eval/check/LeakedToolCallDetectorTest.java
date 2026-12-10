package net.geoprism.geoai.explorer.eval.check;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class LeakedToolCallDetectorTest
{
  /**
   * The answer from the financial-impact session, as the user saw it.
   */
  private static final String OBSERVED = "{\"sparql\":\"PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>\\nPREFIX obj: <https://spn.geoprism.net#>\\nSELECT ?scenarioCode (SUM(?valStruct) AS ?totalStructValue)\\nFROM <https://spn.geoprism.net/spn>\\nWHERE {\\n ?scenario obj:HasFloodRisk ?structure .\\n}\\nGROUP BY ?scenarioCode\"}";

  @Test
  public void detectsObservedLeak()
  {
    assertTrue(LeakedToolCallDetector.isLeakedToolCall(OBSERVED));
  }

  @Test
  public void detectsTruncatedToolInput()
  {
    assertTrue(LeakedToolCallDetector.isLeakedToolCall("{\"sparql\": \"PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> SELECT"));
    assertTrue(LeakedToolCallDetector.isLeakedToolCall("{ \"name\": \"Upper Guad"));
  }

  @Test
  public void detectsFencedToolInput()
  {
    assertTrue(LeakedToolCallDetector.isLeakedToolCall("```json\n{\"name\": \"Upper Guadalupe River\"}\n```"));
  }

  @Test
  public void detectsBareSparqlAsRawOutput()
  {
    assertTrue(LeakedToolCallDetector.isToolInput("PREFIX obj: <https://spn.geoprism.net#>\nSELECT ?s FROM <https://spn.geoprism.net/spn> WHERE { ?s a obj:Structure }"));
    assertTrue(LeakedToolCallDetector.isToolInput("```sparql\nSELECT ?s WHERE { ?s ?p ?o }\n```"));
  }

  @Test
  public void acceptsAnAnswerThatIsARequestedQuery()
  {
    // "What's the SPARQL query for that?" answered inside the ANSWER section
    assertFalse(LeakedToolCallDetector.isLeakedToolCall("```sparql\nSELECT ?s WHERE { ?s ?p ?o }\n```"));
  }

  @Test
  public void acceptsNormalAnswers()
  {
    assertFalse(LeakedToolCallDetector.isLeakedToolCall(null));
    assertFalse(LeakedToolCallDetector.isLeakedToolCall("The study area contains **27,563** people during the day."));
    assertFalse(LeakedToolCallDetector.isLeakedToolCall("| Scenario | Value |\n| --- | --- |\n| No mitigation | $3,971,732,216.82 |"));
  }

  @Test
  public void acceptsAnswersThatQuoteAQuery()
  {
    assertFalse(LeakedToolCallDetector.isLeakedToolCall("I summed the population with this query:\n\n```sparql\nSELECT (SUM(?p) AS ?t) WHERE { ?s obj:pop ?p }\n```"));
  }
}
