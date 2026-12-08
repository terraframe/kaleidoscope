package net.geoprism.geoai.explorer.core.service;

import java.util.regex.Pattern;

import org.apache.jena.query.Query;
import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QueryParseException;

/**
 * Rejects model-written queries that don't say which graph to read.
 *
 * <p>
 * All data is in a named graph and the default graph is empty, so a query with
 * no FROM clause runs without error and returns nothing. The model then tells
 * the user the data doesn't exist. Rejecting the query instead gives the model
 * an error it can correct.
 *
 * <p>
 * A query is accepted when it has a FROM or FROM NAMED clause, or when the word
 * GRAPH appears anywhere in it: a GRAPH block names its graph itself, and adding
 * the word anywhere (even in a string) only makes the check more lenient. A
 * query that doesn't parse is left for the query service to report. FROM is
 * only legal on the outermost query, so subqueries need no checking.
 */
public final class SparqlDataset
{
  public static final String   MISSING_FROM = "Query rejected: it has no FROM clause, so it would read an empty graph and return nothing. Please reform your query and try again.";

  private static final Pattern GRAPH        = Pattern.compile("(?i)\\bGRAPH\\b");

  private SparqlDataset()
  {
  }

  /**
   * @throws IllegalArgumentException
   *           with {@link #MISSING_FROM} when the query names no graph
   */
  public static void require(String statement)
  {
    Query query;

    try
    {
      query = QueryFactory.create(statement);
    }
    catch (QueryParseException e)
    {
      return;
    }

    if (query.getGraphURIs().isEmpty() && query.getNamedGraphURIs().isEmpty() && !GRAPH.matcher(statement).find())
    {
      throw new IllegalArgumentException(MISSING_FROM);
    }
  }
}
