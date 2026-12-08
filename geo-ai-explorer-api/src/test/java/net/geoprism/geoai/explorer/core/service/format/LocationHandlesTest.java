package net.geoprism.geoai.explorer.core.service.format;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

public class LocationHandlesTest
{
  private static final String GRAPH = "https://localhost:4200/lpg/graph_801104/0";

  private static final String SA1   = "https://localhost:4200/lpg#StudyArea-SA1";

  private static final String S0    = "https://localhost:4200/lpg#Structure-0";

  private static final String S1    = "https://localhost:4200/lpg#Structure-1";

  private static LocationHandles handles()
  {
    LocationHandles handles = new LocationHandles(GRAPH);
    handles.shorten("[{\"uri\":\"" + SA1 + "\",\"code\":\"SA1\"}]");
    handles.shorten("[{\"s\":\"" + S0 + "\",\"label\":\"House 0\"},{\"s\":\"" + S1 + "\",\"label\":\"House 1\"}]");
    return handles;
  }

  @Test
  public void testShortenReplacesUriValuesWithHandles()
  {
    LocationHandles handles = new LocationHandles(GRAPH);

    String result = handles.shorten("[{\"s\":\"" + S0 + "\",\"label\":\"House 0\",\"count\":3},{\"s\":\"" + S1 + "\",\"label\":\"see https://example.org\"}]");

    assertEquals("[{\"s\":\"loc:1\",\"label\":\"House 0\",\"count\":3},{\"s\":\"loc:2\",\"label\":\"see https://example.org\"}]", result);
    assertEquals(S0, handles.uriFor("loc:1"));
    assertEquals(S1, handles.uriFor("loc:2"));
  }

  @Test
  public void testShortenReusesHandlesAcrossCalls()
  {
    LocationHandles handles = new LocationHandles(GRAPH);

    handles.shorten("[\"" + S0 + "\"]");

    assertEquals("[\"loc:1\",\"loc:2\"]", handles.shorten("[\"" + S0 + "\",\"" + S1 + "\"]"));
  }

  @Test
  public void testExpandSparql()
  {
    LocationHandles handles = handles();

    String sparql = "SELECT ?uri WHERE { GRAPH <GRAPH> { ?uri obj:LocatedIn loc:1 . FILTER(?uri != <loc:2>) } }";

    assertEquals("SELECT ?uri WHERE { GRAPH <" + GRAPH + "> { ?uri obj:LocatedIn <" + SA1 + "> . FILTER(?uri != <" + S0 + ">) } }", handles.expandSparql(sparql));
  }

  @Test
  public void testExpandSparqlInToolInputJson()
  {
    LocationHandles handles = handles();

    assertEquals("{\"sparql\":\"SELECT * FROM <" + GRAPH + "> WHERE { ?s ?p <" + SA1 + "> }\"}", handles.expandSparql("{\"sparql\":\"SELECT * FROM <GRAPH> WHERE { ?s ?p loc:1 }\"}"));
  }

  @Test
  public void testExpandSparqlLeavesUnknownHandlesAndPrefixedNames()
  {
    LocationHandles handles = handles();

    assertEquals("?s obj:loc:1 loc:99 . ?s obj:Structure-loc ?x", handles.expandSparql("?s obj:loc:1 loc:99 . ?s obj:Structure-loc ?x"));
  }

  @Test
  public void testExpandMarkdownLinks()
  {
    LocationHandles handles = handles();

    assertEquals("- [House 0](" + S0 + ")\n- [House 1](" + S1 + ")", handles.expandMarkdown("- [House 0](loc:2)\n- [House 1](<loc:3>)"));
  }

  @Test
  public void testExpandMarkdownBracketThenLabel()
  {
    LocationHandles handles = handles();

    // gpt-oss sometimes writes "[loc:2] House 0" instead of "[House 0](loc:2)"
    assertEquals("- [House 0](" + S0 + ")  \n- [House 1](" + S1 + ")  \n", handles.expandMarkdown("- [loc:2] House 0  \n- [loc:3] House 1  \n"));
    assertEquals("| [House 0](" + S0 + ") | 2012X |", handles.expandMarkdown("| [loc:2] House 0 | 2012X |"));
  }

  @Test
  public void testExpandMarkdownHandleAsLabel()
  {
    assertEquals("[" + S0 + "](" + S0 + ")", handles().expandMarkdown("[loc:2](loc:2)"));
  }

  @Test
  public void testExpandMarkdownUnknownHandleKeepsLabel()
  {
    assertEquals("See House 9.", handles().expandMarkdown("See [House 9](loc:99)."));
  }

  @Test
  public void testNoneLeavesEverythingAlone()
  {
    String json = "[{\"s\":\"" + S0 + "\"}]";

    assertSame(json, LocationHandles.NONE.shorten(json));
    assertEquals("GRAPH <GRAPH> { loc:1 }", LocationHandles.NONE.expandSparql("GRAPH <GRAPH> { loc:1 }"));
    assertEquals("[A](loc:1)", LocationHandles.NONE.expandMarkdown("[A](loc:1)"));
    assertNull(LocationHandles.NONE.uriFor("loc:1"));
  }

  @Test
  public void testShortenMarkdownRoundTrips()
  {
    LocationHandles handles = new LocationHandles("https://localhost:4200/graph");

    String answer = "The value of [Structure 2012X](https://localhost:4200/lpg#Structure-2012X) is 431,826. [Study Area 1](<https://localhost:4200/lpg#StudyArea-1>) contains it.";

    String shortened = handles.shortenMarkdown(answer);

    assertEquals("The value of [Structure 2012X](loc:1) is 431,826. [Study Area 1](loc:2) contains it.", shortened);
    assertEquals("The value of [Structure 2012X](https://localhost:4200/lpg#Structure-2012X) is 431,826. [Study Area 1](https://localhost:4200/lpg#StudyArea-1) contains it.", handles.expandMarkdown(shortened));

    // The same URI keeps its handle, so the model can use it in SPARQL
    assertEquals("SELECT * WHERE { <https://localhost:4200/lpg#Structure-2012X> ?p ?o }", handles.expandSparql("SELECT * WHERE { loc:1 ?p ?o }"));
    assertEquals(answer, LocationHandles.NONE.shortenMarkdown(answer));
  }
}
