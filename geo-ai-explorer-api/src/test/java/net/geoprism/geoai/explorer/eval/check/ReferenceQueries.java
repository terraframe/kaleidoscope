package net.geoprism.geoai.explorer.eval.check;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.apache.jena.query.Dataset;
import org.apache.jena.rdf.model.Literal;
import org.apache.jena.rdf.model.RDFNode;
import org.apache.jena.rdfconnection.RDFConnection;

import net.geoprism.geoai.explorer.eval.EvalSettings;
import net.geoprism.geoai.explorer.eval.scenario.Scenario.NumbersExpectation;

/**
 * Runs the reference queries in {@code llm-eval/references/<name>.rq} against
 * the test data. A reference query computes the right answer to a question
 * directly, so a numbers check compares the model's answer with it rather
 * than with a hard-coded value that would go stale when the data changes.
 */
public class ReferenceQueries
{
  public static final String REFERENCE_ROOT = EvalSettings.RESOURCE_ROOT + "/references/";

  /**
   * One result row: column name to value. Numbers are {@link Double}, other
   * literals their lexical form, resources their URI.
   */
  public record Row(Map<String, Object> values)
  {
    public Object get(String column)
    {
      return values.get(column);
    }
  }

  /**
   * What a numbers check expects to find in an answer.
   */
  public record Expected(List<Double> numbers, List<String> texts, int rowCount)
  {
  }

  private final Supplier<Dataset>      dataset;

  private final Map<String, List<Row>> cache = new ConcurrentHashMap<>();

  public ReferenceQueries(Supplier<Dataset> dataset)
  {
    this.dataset = dataset;
  }

  public static boolean exists(String name)
  {
    return ReferenceQueries.class.getClassLoader().getResource(REFERENCE_ROOT + name + ".rq") != null;
  }

  public static String text(String name)
  {
    try (InputStream stream = ReferenceQueries.class.getClassLoader().getResourceAsStream(REFERENCE_ROOT + name + ".rq"))
    {
      if (stream == null)
      {
        throw new IllegalArgumentException("Reference query not found: " + REFERENCE_ROOT + name + ".rq");
      }

      return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
    }
    catch (IOException e)
    {
      throw new UncheckedIOException(e);
    }
  }

  public List<Row> rows(String name)
  {
    return cache.computeIfAbsent(name, key -> run(text(key)));
  }

  /**
   * The values a numbers expectation asks for, after its column, where and
   * limit filters.
   */
  public Expected expected(NumbersExpectation expectation)
  {
    List<Row> rows = rows(expectation.ref()).stream() //
        .filter(row -> expectation.where().entrySet().stream().allMatch(entry -> {
          Object value = row.get(entry.getKey());

          return value != null && sameValue(value, entry.getValue());
        })) //
        .limit(expectation.limit() == null ? Long.MAX_VALUE : expectation.limit()) //
        .toList();

    List<Double> numbers = new ArrayList<>();
    List<String> texts = new ArrayList<>();

    for (Row row : rows)
    {
      row.values().forEach((column, value) -> {
        boolean wanted = expectation.columns() == null ? value instanceof Double : expectation.columns().contains(column);

        if (wanted && value instanceof Double number)
        {
          numbers.add(number);
        }

        if (expectation.textColumns().contains(column) && value != null)
        {
          texts.add(value.toString());
        }
      });
    }

    return new Expected(numbers, texts, rows.size());
  }

  private static boolean sameValue(Object value, String wanted)
  {
    if (value instanceof Double number)
    {
      try
      {
        return number == Double.parseDouble(wanted);
      }
      catch (NumberFormatException e)
      {
        return false;
      }
    }

    return value.toString().equals(wanted);
  }

  /**
   * The ?uri values of a reference query.
   */
  public Set<String> uris(String name)
  {
    return uriSet(rows(name));
  }

  /**
   * The ?uri values a statement returns on the test data, such as a map
   * statement.
   */
  public Set<String> urisOf(String sparql)
  {
    return uriSet(run(sparql));
  }

  private static Set<String> uriSet(List<Row> rows)
  {
    return rows.stream().map(row -> row.get("uri")).filter(uri -> uri != null).map(Object::toString).collect(Collectors.toCollection(LinkedHashSet::new));
  }

  private List<Row> run(String sparql)
  {
    List<Row> rows = new ArrayList<>();

    try (RDFConnection connection = RDFConnection.connect(dataset.get()))
    {
      connection.querySelect(sparql, solution -> {
        Map<String, Object> values = new LinkedHashMap<>();

        solution.varNames().forEachRemaining(name -> values.put(name, convert(solution.get(name))));

        rows.add(new Row(values));
      });
    }

    return rows;
  }

  private static Object convert(RDFNode node)
  {
    if (node == null)
    {
      return null;
    }

    if (node.isLiteral())
    {
      Literal literal = node.asLiteral();

      Object value;

      try
      {
        value = literal.getValue();
      }
      catch (RuntimeException e)
      {
        value = null;
      }

      if (value instanceof Number number)
      {
        return number.doubleValue();
      }

      return literal.getLexicalForm();
    }

    if (node.isURIResource())
    {
      return node.asResource().getURI();
    }

    return node.toString();
  }
}
