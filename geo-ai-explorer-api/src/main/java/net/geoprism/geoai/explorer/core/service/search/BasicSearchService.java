/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service.search;

import java.util.ArrayList;
import java.util.regex.Pattern;
import java.util.Locale;
import java.util.Comparator;
import java.util.List;

import org.apache.jena.query.ParameterizedSparqlString;
import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QuerySolution;
import org.apache.jena.query.ResultSet;
import org.apache.jena.rdfconnection.RDFConnection;
import org.apache.jena.sparql.util.FmtUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import net.geoprism.geoai.explorer.core.config.AppProperties;
import net.geoprism.geoai.explorer.core.model.Location;
import net.geoprism.geoai.explorer.core.model.LocationPage;
import net.geoprism.geoai.explorer.core.model.NameResolutionResult;
import net.geoprism.geoai.explorer.core.service.GraphQueryService;

/**
 * This class basically provides a SPARQL basic text comparison lookup
 * functionality.
 */
@Service
public class BasicSearchService
{
  @Autowired
  protected GraphQueryService graph;

  @Autowired
  protected AppProperties     properties;

  protected String getSparqlQuery()
  {
    return """
        SELECT ?uri ?type ?code ?label ?wkt
        FROM <%s>
        WHERE {
          ?uri lpgs:GeoObject-code ?code .
          ?uri rdfs:label ?label .
          ?uri a ?type .

          FILTER(CONTAINS(LCASE(STR(?label)), LCASE(STR(?query))))

          OPTIONAL {
            ?uri geo:hasGeometry ?g .
            ?g geo:asWKT ?wkt .
          }
        }
        ORDER BY ASC(?label)
              """.formatted(properties.getSparqlGraph());
  }

  protected String getNameResolutionQuery()
  {
    return """
          PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
          PREFIX text: <http://jena.apache.org/text#>
          PREFIX lpg: <%s>

          SELECT ?uri ?type ?code ?label
          FROM <%s>
          WHERE {
            (?uri ?score) text:query (rdfs:label ?query) .
            ?uri lpg:GeoObject-code ?code .
            ?uri rdfs:label ?label .
            ?uri a ?type .
          }
          ORDER BY DESC(?score)
          LIMIT 100 OFFSET 0
        """.formatted(properties.getLpgPrefix(), properties.getSparqlGraph());
  }

  public LocationPage fullTextLookup(String query, int offset, int limit)
  {
    List<Location> results = new ArrayList<>();

    try (RDFConnection conn = graph.createConnection())
    {
      {
        String sparql = getSparqlQuery() + " LIMIT " + limit + " OFFSET " + offset;

        ParameterizedSparqlString pss = new ParameterizedSparqlString();
        pss.setCommandText(sparql);
        pss.setLiteral("query", query);

        try (QueryExecution qe = conn.query(pss.asQuery()))
        {
          ResultSet rs = qe.execSelect();

          while (rs.hasNext())
          {
            QuerySolution qs = rs.next();

            String uri = GraphQueryService.getResourceUri(qs, "uri");
            String type = GraphQueryService.readString(qs, "type");
            String code = GraphQueryService.readString(qs, "code");
            String label = GraphQueryService.readString(qs, "label");
            String wkt = GraphQueryService.readString(qs, "wkt");

            results.add(new Location(uri, type, code, label, GraphQueryService.parseGeometry(wkt)));
          }
        }
      }

      LocationPage page = new LocationPage();
      page.setLocations(results);
      page.setCount(results.size());
      page.setLimit(limit);
      page.setOffset(offset);
      page.setStatement(getSparqlQuery().replace("?query", FmtUtils.stringForString(query)));

      return page;
    }
  }

  /**
   * Most results the name_resolution tool returns. The prompt lets the model
   * list at most five to the user.
   */
  public static final int        MAX_NAME_RESOLUTION_RESULTS = 10;

  /**
   * A local type name the model may pass, such as ProjectArea.
   */
  private static final Pattern   TYPE_NAME                   = Pattern.compile("[A-Za-z][A-Za-z0-9_]*");

  public List<NameResolutionResult> nameResolution(String query)
  {
    return nameResolution(query, null);
  }

  /**
   * Looks an object up by name, for the name_resolution tool.
   *
   * <p>
   * Results whose label equals the name (ignoring case and spacing) are marked
   * as exact matches and come first. Types are local names (ProjectArea, not
   * its full IRI) so the model can tell the kinds of object apart. At most
   * {@link #MAX_NAME_RESOLUTION_RESULTS} are returned.
   *
   * @param type
   *          optional local type name: only objects of this type. When it
   *          matches nothing (or isn't a valid name), every type is returned,
   *          so a wrong type isn't mistaken for "not found".
   */
  public List<NameResolutionResult> nameResolution(String query, String type)
  {
    List<NameResolutionResult> results = List.of();

    if (type != null && TYPE_NAME.matcher(type).matches())
    {
      results = lookup(query, properties.getLpgPrefix() + type);
    }

    if (results.isEmpty())
    {
      results = lookup(query, null);
    }

    String name = normalizeName(query);

    return results.stream() //
        .map(result -> {
          result.setExactMatch(normalizeName(result.getLabel()).equals(name));
          result.setType(localName(result.getType()));

          return result;
        }) //
        .sorted(Comparator.comparing(NameResolutionResult::isExactMatch).reversed()) // stable: keeps the search's ranking
        .limit(MAX_NAME_RESOLUTION_RESULTS) //
        .toList();
  }

  private static String normalizeName(String name)
  {
    return name == null ? "" : name.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
  }

  private static String localName(String iri)
  {
    int index = Math.max(iri.lastIndexOf('#'), iri.lastIndexOf('/'));

    return index >= 0 ? iri.substring(index + 1) : iri;
  }

  private List<NameResolutionResult> lookup(String query, String typeIri)
  {
    List<NameResolutionResult> results = new ArrayList<NameResolutionResult>();

    try (RDFConnection conn = graph.createConnection())
    {
      String sparql = getNameResolutionQuery();

      if (typeIri != null)
      {
        sparql = sparql.replace("?uri a ?type .", "?uri a ?type .\n            FILTER(?type = ?wantedType)");
      }

      System.out.println("BasicSearchService.nameResolution - EXECUTING QUERY");
      System.out.println(sparql);
      System.out.println();

      // Use ParameterizedSparqlString to inject the URI safely
      ParameterizedSparqlString pss = new ParameterizedSparqlString();
      pss.setCommandText(sparql);

      pss.setLiteral("query", query);

      if (typeIri != null)
      {
        pss.setIri("wantedType", typeIri);
      }

      try (QueryExecution qe = conn.query(pss.asQuery()))
      {
        ResultSet rs = qe.execSelect();

        while (rs.hasNext())
        {
          QuerySolution qs = rs.next();

          String uri = qs.getResource("uri").getURI();
          String type = qs.getResource("type").getURI();
          String code = qs.getLiteral("code").getString();
          String label = qs.getLiteral("label").getString();

          results.add(new NameResolutionResult(uri, type, code, label, false));
        }
      }
    }

    return results;
  }

}
