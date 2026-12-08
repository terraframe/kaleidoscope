package net.geoprism.geoai.explorer.core.service;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.apache.jena.query.QueryFactory;
import org.apache.jena.query.QueryParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import net.geoprism.geoai.explorer.core.config.AppProperties;

/**
 * Corrects the declarations of the well-known prefixes in SPARQL the model
 * writes, before it runs.
 *
 * <p>
 * The model sometimes binds a familiar prefix to the wrong IRI, most often
 * {@code rdf:} to {@code http://www.w3.org/1999/02/22-rdf-schema#}, a mix of
 * the rdf and rdfs namespaces. The query then parses and runs but matches
 * nothing, and the model reports that the data doesn't exist. It also
 * sometimes uses a prefix without declaring it.
 *
 * <p>
 * For the prefixes the prompt lists, a declaration with a different IRI is
 * rewritten to the right one, and a missing declaration is added. Other
 * prefixes are left alone.
 */
@Component
public class SparqlPrefixes
{
  private static final Logger log = LoggerFactory.getLogger(SparqlPrefixes.class);

  /**
   * A PREFIX declaration: group 1 is the name, group 2 the IRI.
   */
  private static final Pattern DECLARATION = Pattern.compile("(?i)\\bPREFIX\\s+([A-Za-z][\\w.-]*)\\s*:\\s*<([^>]*)>");

  /**
   * Jena's message for a prefix that is used but not declared.
   */
  private static final Pattern UNRESOLVED  = Pattern.compile("Unresolved prefixed name: ([A-Za-z][\\w.-]*):");

  private final Map<String, String> known;

  @Autowired
  public SparqlPrefixes(AppProperties properties)
  {
    this(properties.getLpgPrefix());
  }

  /**
   * @param objectPrefix
   *          the IRI of the {@code obj:} prefix (the SPN namespace)
   */
  public SparqlPrefixes(String objectPrefix)
  {
    // The same prefixes the chat prompt lists (ChatPromptService.prefixes).
    Map<String, String> prefixes = new LinkedHashMap<>();
    prefixes.put("rdf", "http://www.w3.org/1999/02/22-rdf-syntax-ns#");
    prefixes.put("rdfs", "http://www.w3.org/2000/01/rdf-schema#");
    prefixes.put("skos", "http://www.w3.org/2004/02/skos/core#");
    prefixes.put("dct", "http://purl.org/dc/terms/");
    prefixes.put("geo", "http://www.opengis.net/ont/geosparql#");
    prefixes.put("xsd", "http://www.w3.org/2001/XMLSchema#");
    prefixes.put("sf", "http://www.opengis.net/ont/sf#");
    prefixes.put("obj", objectPrefix);

    this.known = Map.copyOf(prefixes);
  }

  /**
   * The statement with its well-known prefix declarations corrected and any
   * missing ones added. A statement that doesn't parse for another reason is
   * returned with only the corrections, so running it reports the real error.
   */
  public String correct(String statement)
  {
    if (statement == null || statement.isBlank())
    {
      return statement;
    }

    String corrected = rewriteDeclarations(statement);

    // Each pass adds one missing declaration; there are only so many.
    for (int i = 0; i <= known.size(); i++)
    {
      try
      {
        QueryFactory.create(corrected);

        break;
      }
      catch (QueryParseException e)
      {
        Matcher matcher = UNRESOLVED.matcher(String.valueOf(e.getMessage()));
        String iri = matcher.find() ? known.get(matcher.group(1)) : null;

        if (iri == null)
        {
          break;
        }

        corrected = "PREFIX " + matcher.group(1) + ": <" + iri + ">\n" + corrected;
      }
      catch (RuntimeException e)
      {
        // Not a parse problem this class can fix: leave it to the query.
        break;
      }
    }

    if (!corrected.equals(statement))
    {
      log.info("Corrected the prefixes of a model-written SPARQL statement");
    }

    return corrected;
  }

  private String rewriteDeclarations(String statement)
  {
    Matcher matcher = DECLARATION.matcher(statement);
    StringBuilder result = new StringBuilder();

    while (matcher.find())
    {
      String iri = known.get(matcher.group(1));
      String replacement = iri == null || iri.equals(matcher.group(2)) ? matcher.group() : "PREFIX " + matcher.group(1) + ": <" + iri + ">";

      matcher.appendReplacement(result, Matcher.quoteReplacement(replacement));
    }

    matcher.appendTail(result);

    return result.toString();
  }
}
