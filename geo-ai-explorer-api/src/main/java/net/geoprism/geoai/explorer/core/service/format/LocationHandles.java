package net.geoprism.geoai.explorer.core.service.format;

import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Replaces the full URIs in tool results with short handles ({@code loc:N})
 * before the model sees them, and expands the handles the model writes back
 * into full URIs.
 *
 * <p>
 * Some models (gpt-oss-120b on Bedrock) reliably garble long URIs when they
 * have to copy several of them from tool results: the first one comes out
 * intact and the second or third degenerates into garbage. With short handles
 * the model never has to copy a URI.
 * </p>
 *
 * <p>
 * The graph IRI is handled the same way: the prompt shows it as {@code <GRAPH>}
 * and {@link #expandSparql(String)} substitutes the real IRI.
 * </p>
 */
public class LocationHandles
{
  /**
   * Leaves everything untouched. Used by response formats that work with full
   * URIs.
   */
  public static final LocationHandles NONE                = new LocationHandles(null, false);

  public static final String          GRAPH_PLACEHOLDER   = "GRAPH";

  private static final String         PREFIX              = "loc:";

  /**
   * A JSON string value consisting solely of an absolute http(s) URI.
   */
  private static final Pattern        JSON_URI_VALUE      = Pattern.compile("\"(https?://[^\"\\\\\\s]+)\"");

  /**
   * A handle, not preceded by characters that would make it part of a larger
   * IRI or prefixed name.
   */
  private static final Pattern        HANDLE              = Pattern.compile("(?<![\\w:/#.\\-])loc:(\\d+)(?!\\w)");

  private static final Pattern        BRACKETED_HANDLE    = Pattern.compile("<\\s*loc:(\\d+)\\s*>");

  private static final Pattern        GRAPH               = Pattern.compile("<\\s*" + GRAPH_PLACEHOLDER + "\\s*>");

  /** A markdown link whose target is a full http(s) URI: [label](uri) */
  private static final Pattern        MARKDOWN_URI_LINK   = Pattern.compile("(\\[[^\\]\\n]*\\]\\()\\s*<?\\s*(https?://[^\\s)>]+)\\s*>?\\s*\\)");

  /** [label](loc:N) or [label](<loc:N>) */
  private static final Pattern        MARKDOWN_LINK       = Pattern.compile("\\[([^\\]\\n]*)\\]\\(\\s*<?\\s*loc:(\\d+)\\s*>?\\s*\\)");

  /** [loc:N] Label, written instead of [Label](loc:N) */
  private static final Pattern        BRACKET_THEN_LABEL  = Pattern.compile("\\[\\s*loc:(\\d+)\\s*\\][ \\t]*([^\\n|\\[\\]()]*[^\\s|\\[\\]()])");

  private final boolean               enabled;

  private final String                graphIri;

  private final Map<String, String>   handleToUri         = new HashMap<>();

  private final Map<String, String>   uriToHandle         = new HashMap<>();

  public LocationHandles(String graphIri)
  {
    this(graphIri, true);
  }

  private LocationHandles(String graphIri, boolean enabled)
  {
    this.graphIri = graphIri;
    this.enabled = enabled;
  }

  public boolean isEnabled()
  {
    return enabled;
  }

  /**
   * Replaces every JSON string value which is a full URI with its handle.
   */
  public synchronized String shorten(String toolResultJson)
  {
    if (!enabled || toolResultJson == null)
    {
      return toolResultJson;
    }

    Matcher matcher = JSON_URI_VALUE.matcher(toolResultJson);
    StringBuilder result = new StringBuilder();

    while (matcher.find())
    {
      String uri = matcher.group(1);

      matcher.appendReplacement(result, Matcher.quoteReplacement("\"" + handleFor(uri) + "\""));
    }

    matcher.appendTail(result);

    return result.toString();
  }

  /**
   * Replaces the full URI targets of markdown links with handles, the reverse
   * of {@link #expandMarkdown(String)}. Used on earlier answers in the
   * conversation history, which the browser holds with full URIs, so that the
   * model sees the same handles it is asked to write.
   */
  public synchronized String shortenMarkdown(String markdown)
  {
    if (!enabled || markdown == null)
    {
      return markdown;
    }

    return replace(MARKDOWN_URI_LINK, markdown, m -> m.group(1) + handleFor(m.group(2)) + ")");
  }

  /**
   * Expands handles and the graph placeholder in SPARQL (or in text which
   * contains SPARQL, such as a tool call's JSON input) into full IRIs.
   * Unknown handles are left as they are.
   */
  public synchronized String expandSparql(String sparql)
  {
    if (!enabled || sparql == null)
    {
      return sparql;
    }

    String result = sparql;

    if (graphIri != null)
    {
      result = GRAPH.matcher(result).replaceAll(Matcher.quoteReplacement("<" + graphIri + ">"));
    }

    result = replace(BRACKETED_HANDLE, result, m -> {
      String uri = handleToUri.get(m.group(1));

      return uri != null ? "<" + uri + ">" : m.group();
    });

    return replace(HANDLE, result, m -> {
      String uri = handleToUri.get(m.group(1));

      return uri != null ? "<" + uri + ">" : m.group();
    });
  }

  /**
   * Expands handles in the markdown answer into markdown links to the full
   * URIs. Links to unknown handles are reduced to their label.
   */
  public synchronized String expandMarkdown(String markdown)
  {
    if (!enabled || markdown == null)
    {
      return markdown;
    }

    String result = replace(MARKDOWN_LINK, markdown, m -> {
      String label = m.group(1).trim();
      String uri = handleToUri.get(m.group(2));

      if (uri == null)
      {
        return label;
      }

      if (label.isEmpty() || HANDLE.matcher(label).matches())
      {
        label = uri;
      }

      return "[" + label + "](" + uri + ")";
    });

    result = replace(BRACKET_THEN_LABEL, result, m -> {
      String uri = handleToUri.get(m.group(1));
      String label = m.group(2).trim();

      return uri != null ? "[" + label + "](" + uri + ")" : label;
    });

    return replace(HANDLE, result, m -> {
      String uri = handleToUri.get(m.group(1));

      return uri != null ? uri : m.group();
    });
  }

  /**
   * The URI for a handle, or null when the handle is unknown.
   */
  public synchronized String uriFor(String handle)
  {
    if (handle == null || !handle.startsWith(PREFIX))
    {
      return null;
    }

    return handleToUri.get(handle.substring(PREFIX.length()));
  }

  private String handleFor(String uri)
  {
    String handle = uriToHandle.get(uri);

    if (handle == null)
    {
      String number = Integer.toString(handleToUri.size() + 1);

      handleToUri.put(number, uri);
      uriToHandle.put(uri, number);

      handle = number;
    }

    return PREFIX + handle;
  }

  private static String replace(Pattern pattern, String input, java.util.function.Function<Matcher, String> replacement)
  {
    Matcher matcher = pattern.matcher(input);
    StringBuilder result = new StringBuilder();

    while (matcher.find())
    {
      matcher.appendReplacement(result, Matcher.quoteReplacement(replacement.apply(matcher)));
    }

    matcher.appendTail(result);

    return result.toString();
  }
}
