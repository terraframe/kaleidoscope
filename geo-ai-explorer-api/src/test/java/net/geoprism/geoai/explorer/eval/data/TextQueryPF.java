package net.geoprism.geoai.explorer.eval.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import org.apache.jena.datatypes.xsd.XSDDatatype;
import org.apache.jena.graph.Graph;
import org.apache.jena.graph.Node;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.graph.Triple;
import org.apache.jena.sparql.core.Var;
import org.apache.jena.sparql.engine.ExecutionContext;
import org.apache.jena.sparql.engine.QueryIterator;
import org.apache.jena.sparql.engine.binding.Binding;
import org.apache.jena.sparql.engine.binding.BindingBuilder;
import org.apache.jena.sparql.engine.iterator.QueryIterPlainWrapper;
import org.apache.jena.sparql.pfunction.PropFuncArg;
import org.apache.jena.sparql.pfunction.PropertyFunctionBase;
import org.apache.jena.sparql.pfunction.PropertyFunctionRegistry;
import org.apache.jena.vocabulary.RDFS;

/**
 * A stand-in for jena-text's {@code text:query} property function, so name
 * resolution works against the in-memory test data without a Lucene index.
 *
 * Supported forms, as used by {@code BasicSearchService} and
 * {@code JenaSearchService}:
 *
 * <pre>
 * ?uri text:query 'words' .
 * ?uri text:query (rdfs:label 'words') .
 * ?uri text:query (rdfs:label 'words' 10) .
 * (?uri ?score) text:query (rdfs:label 'words') .
 * </pre>
 *
 * Matching is case-insensitive on whole words. A label scores the share of
 * query words it contains, plus a bonus when it contains the whole phrase or
 * equals it. Labels with no matching word are left out, which is close to
 * Lucene's default OR query.
 */
public class TextQueryPF extends PropertyFunctionBase
{
  public static final String  URI          = "http://jena.apache.org/text#query";

  private static final Pattern WORD        = Pattern.compile("[\\p{L}\\p{N}]+");

  private static final List<String> OPERATORS = List.of("and", "or", "not");

  public static void register()
  {
    PropertyFunctionRegistry.get().put(URI, TextQueryPF.class);
  }

  @Override
  public QueryIterator exec(Binding binding, PropFuncArg argSubject, Node predicate, PropFuncArg argObject, ExecutionContext execCxt)
  {
    Node subject;
    Node scoreNode = null;

    if (argSubject.isList())
    {
      subject = value(binding, argSubject.getArg(0));
      scoreNode = argSubject.getArgListSize() > 1 ? argSubject.getArg(1) : null;
    }
    else
    {
      subject = value(binding, argSubject.getArg());
    }

    Node property = RDFS.label.asNode();
    Node queryNode;
    int limit = Integer.MAX_VALUE;

    if (argObject.isList())
    {
      List<Node> args = argObject.getArgList();

      int index = 0;

      if (args.get(0).isURI())
      {
        property = args.get(0);
        index = 1;
      }

      queryNode = value(binding, args.get(index));

      if (args.size() > index + 1)
      {
        limit = Integer.parseInt(value(binding, args.get(index + 1)).getLiteralLexicalForm());
      }
    }
    else
    {
      queryNode = value(binding, argObject.getArg());
    }

    if (queryNode == null || !queryNode.isLiteral())
    {
      return QueryIterPlainWrapper.create(List.<Binding> of().iterator(), execCxt);
    }

    String query = queryNode.getLiteralLexicalForm();
    List<String> words = words(query);

    Graph graph = execCxt.getActiveGraph();

    Map<Node, Double> best = new HashMap<>();

    graph.find(subject != null && !subject.isVariable() ? subject : Node.ANY, property, Node.ANY).forEach((Triple triple) -> {
      if (triple.getObject().isLiteral())
      {
        double score = score(query, words, triple.getObject().getLiteralLexicalForm());

        if (score > 0)
        {
          best.merge(triple.getSubject(), score, Math::max);
        }
      }
    });

    List<Map.Entry<Node, Double>> ranked = new ArrayList<>(best.entrySet());
    ranked.sort(Map.Entry.<Node, Double> comparingByValue().reversed());

    List<Binding> results = new ArrayList<>();

    for (Map.Entry<Node, Double> entry : ranked)
    {
      if (results.size() >= limit)
      {
        break;
      }

      BindingBuilder builder = Binding.builder(binding);

      if (subject != null && subject.isVariable())
      {
        builder.add(Var.alloc(subject), entry.getKey());
      }

      if (scoreNode != null)
      {
        Node scoreLiteral = NodeFactory.createLiteralDT(Float.toString(entry.getValue().floatValue()), XSDDatatype.XSDfloat);

        if (scoreNode.isVariable())
        {
          Node bound = binding.get(Var.alloc(scoreNode));

          if (bound == null)
          {
            builder.add(Var.alloc(scoreNode), scoreLiteral);
          }
        }
      }

      results.add(builder.build());
    }

    return QueryIterPlainWrapper.create(results.iterator(), execCxt);
  }

  static double score(String query, List<String> words, String label)
  {
    if (words.isEmpty())
    {
      return 0;
    }

    List<String> labelWords = words(label);

    long matched = words.stream().filter(labelWords::contains).count();

    if (matched == 0)
    {
      return 0;
    }

    double score = (double) matched / words.size();

    String normalizedQuery = String.join(" ", words);
    String normalizedLabel = String.join(" ", labelWords);

    if (normalizedLabel.contains(normalizedQuery))
    {
      score += 0.5;
    }

    if (normalizedLabel.equals(normalizedQuery))
    {
      score += 0.5;
    }

    return score;
  }

  static List<String> words(String text)
  {
    List<String> words = new ArrayList<>();

    var matcher = WORD.matcher(text.toLowerCase(Locale.ROOT));

    while (matcher.find())
    {
      String word = matcher.group();

      if (!OPERATORS.contains(word))
      {
        words.add(word);
      }
    }

    return words;
  }

  private static Node value(Binding binding, Node node)
  {
    if (node != null && node.isVariable())
    {
      Node bound = binding.get(Var.alloc(node));

      return bound != null ? bound : node;
    }

    return node;
  }
}
