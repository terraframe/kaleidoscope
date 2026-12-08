package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

public class SparqlDatasetTest
{
  private static final String PREFIXES = "PREFIX obj: <https://spn.geoprism.net#> PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> ";

  private static void rejected(String query)
  {
    IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> SparqlDataset.require(query));

    assertEquals(SparqlDataset.MISSING_FROM, e.getMessage());
  }

  private static void accepted(String query)
  {
    assertDoesNotThrow(() -> SparqlDataset.require(query));
  }

  @Test
  public void queryWithoutFromIsRejected()
  {
    rejected(PREFIXES + "SELECT ?area WHERE { ?area rdf:type obj:ProjectArea ; obj:GeoObject-code \"1\" } LIMIT 1");
  }

  @Test
  public void subqueriesWithoutFromAreStillRejected()
  {
    rejected(PREFIXES + "SELECT (SUM(?pop) AS ?total) WHERE { { SELECT DISTINCT ?s ?pop WHERE { ?s obj:Structure-pop2pmu65 ?pop } } }");
  }

  @Test
  public void queryWithFromIsAccepted()
  {
    accepted(PREFIXES + "SELECT ?s FROM <https://spn.geoprism.net/spn> WHERE { ?s rdf:type obj:Structure }");
  }

  @Test
  public void queryWithFromAndSubqueriesIsAccepted()
  {
    // FROM is only legal on the outermost query; subqueries read the same graph.
    accepted(PREFIXES + "SELECT (SUM(?pop) AS ?total) FROM <https://spn.geoprism.net/spn> WHERE { { SELECT DISTINCT ?s ?pop WHERE { ?s obj:Structure-pop2pmu65 ?pop } } }");
  }

  @Test
  public void queryWithFromNamedIsAccepted()
  {
    accepted(PREFIXES + "SELECT ?s FROM NAMED <https://spn.geoprism.net/spn> WHERE { GRAPH ?g { ?s rdf:type obj:Structure } }");
  }

  @Test
  public void graphBlockIsAccepted()
  {
    accepted(PREFIXES + "SELECT ?s WHERE { GRAPH <https://spn.geoprism.net/spn> { ?s rdf:type obj:Structure } }");
  }

  @Test
  public void graphInsideFilterNotExistsIsAccepted()
  {
    accepted(PREFIXES + "SELECT ?s WHERE { GRAPH <https://spn.geoprism.net/spn> { ?s rdf:type obj:Structure } FILTER NOT EXISTS { GRAPH <https://spn.geoprism.net/spn> { ?s obj:LocatedIn ?p } } }");
  }

  @Test
  public void graphInsideStringIsAccepted()
  {
    // Over-lenient, but harmless: such a query fails or works on its own merits.
    accepted(PREFIXES + "SELECT ?s WHERE { ?s rdf:type obj:Structure ; obj:GeoObject-code \"graph\" }");
  }

  @Test
  public void unparseableQueryIsLeftForTheQueryService()
  {
    accepted("SELECT ?s WHERE { ?s ?p }");
    accepted("");
  }
}
