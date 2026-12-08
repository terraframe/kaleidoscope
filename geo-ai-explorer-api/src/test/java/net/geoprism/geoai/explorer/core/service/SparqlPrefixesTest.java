package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.apache.jena.query.QueryFactory;
import org.junit.jupiter.api.Test;

public class SparqlPrefixesTest
{
  private static final String       RDF      = "http://www.w3.org/1999/02/22-rdf-syntax-ns#";

  private static final String       OBJ      = "https://spn.geoprism.net#";

  private final SparqlPrefixes      prefixes = new SparqlPrefixes(OBJ);

  @Test
  public void rewritesAWrongIriForAKnownPrefix()
  {
    // The mistake gpt-oss makes: rdf's date path with rdfs's name.
    String query = """
        PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-schema#>
        PREFIX obj: <https://spn.geoprism.net#>
        SELECT ?parcel WHERE { ?parcel rdf:type obj:LandParcel }""";

    String corrected = prefixes.correct(query);

    assertTrue(corrected.contains("PREFIX rdf: <" + RDF + ">"), corrected);
    assertFalse(corrected.contains("22-rdf-schema#"), corrected);
    assertEquals(RDF, QueryFactory.create(corrected).getPrefixMapping().getNsPrefixURI("rdf"));
  }

  @Test
  public void leavesCorrectQueriesUnchanged()
  {
    String query = """
        PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
        PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
        PREFIX obj: <https://spn.geoprism.net#>
        SELECT ?s ?l WHERE { ?s rdf:type obj:Structure ; rdfs:label ?l }""";

    assertEquals(query, prefixes.correct(query));
  }

  @Test
  public void leavesFullIrisUnchanged()
  {
    String query = "SELECT ?s WHERE { ?s <" + RDF + "type> <" + OBJ + "Structure> }";

    assertEquals(query, prefixes.correct(query));
  }

  @Test
  public void addsMissingDeclarations()
  {
    String query = """
        PREFIX obj: <https://spn.geoprism.net#>
        SELECT ?g WHERE { ?s rdf:type obj:Structure ; geo:hasGeometry ?g }""";

    String corrected = prefixes.correct(query);

    var mapping = QueryFactory.create(corrected).getPrefixMapping();

    assertEquals(RDF, mapping.getNsPrefixURI("rdf"));
    assertEquals("http://www.opengis.net/ont/geosparql#", mapping.getNsPrefixURI("geo"));
  }

  @Test
  public void addsADeclarationEvenWithLowercaseKeyword()
  {
    String query = "prefix obj: <https://spn.geoprism.net#> select ?s where { ?s rdf:type obj:Structure }";

    assertEquals(RDF, QueryFactory.create(prefixes.correct(query)).getPrefixMapping().getNsPrefixURI("rdf"));
  }

  @Test
  public void leavesUnknownPrefixesAlone()
  {
    String query = """
        PREFIX ex: <http://example.org/whatever#>
        SELECT ?s WHERE { ?s ex:p ?o }""";

    assertEquals(query, prefixes.correct(query));
  }

  @Test
  public void undeclaredUnknownPrefixIsLeftForTheQueryToReport()
  {
    String query = "SELECT ?s WHERE { ?s ex:p ?o }";

    assertEquals(query, prefixes.correct(query));
  }

  @Test
  public void otherwiseBrokenQueryKeepsItsError()
  {
    // Wrong prefix fixed, but the missing brace is still there for Jena to report.
    String query = "PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-schema#> SELECT ?s WHERE { ?s rdf:type ?t ";

    String corrected = prefixes.correct(query);

    assertTrue(corrected.contains("<" + RDF + ">"), corrected);
    assertTrue(corrected.endsWith("?s rdf:type ?t "), corrected);
  }

  @Test
  public void objectPrefixComesFromConfiguration()
  {
    SparqlPrefixes other = new SparqlPrefixes("https://example.org/lpg#");

    String corrected = other.correct("PREFIX obj: <https://spn.geoprism.net#> SELECT ?s WHERE { ?s a obj:Structure }");

    assertTrue(corrected.contains("PREFIX obj: <https://example.org/lpg#>"), corrected);
  }

  @Test
  public void blankStatementIsReturnedAsIs()
  {
    assertEquals("", prefixes.correct(""));
  }
}
