package net.geoprism.geoai.explorer.core.service.format;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import net.geoprism.geoai.explorer.core.config.AppProperties;
import net.geoprism.geoai.explorer.core.model.PromptResponse;
import net.geoprism.geoai.explorer.core.service.LeakedToolCall;
import net.geoprism.geoai.explorer.core.service.LeakedToolCallException;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessBedrockApiFormat;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessBedrockModelConfig;
import tools.jackson.databind.json.JsonMapper;

/**
 * The final answer is plain text with section headers, parsed by the
 * application, and locations are referenced by short handles instead of full
 * URIs. No structured output.
 *
 * <p>
 * Built for gpt-oss-120b on Bedrock, whose answers degenerate into garbage
 * when it has to write markdown inside a JSON string or copy several long URIs.
 * In testing (December 2026, mock data) this format gave clean, parseable
 * answers on every run on Converse and on Mantle Chat Completions.
 * </p>
 */
@Component
public class SectionedResponseFormat implements ResponseFormat
{
  public static final String  NAME          = "sectioned";

  private static final Logger log           = LoggerFactory.getLogger(SectionedResponseFormat.class);

  private static final String ANSWER        = "ANSWER";

  private static final String LOCATION      = "LOCATION";

  /**
   * Output tokens per model call, reasoning included. On mock data gpt-oss used
   * a median of 286 and at most 1,194; the cap leaves room for longer real
   * answers while stopping a runaway generation early instead of letting it
   * run until the harness's own limit.
   */
  static final int            MAX_TOKENS    = 4096;

  private static final String AMBIGUOUS     = "AMBIGUOUS";

  private static final String MAP_STATEMENT = "MAP_STATEMENT";

  private static final String MAP_DESCRIPTION = "MAP_DESCRIPTION";

  /** A markdown link, [label](target): the description keeps only the label. */
  private static final Pattern MARKDOWN_LINK = Pattern.compile("\\[([^\\]]*)\\]\\([^)]*\\)");

  /**
   * A section header line, such as "### AMBIGUOUS". Tolerates other header
   * levels, bold markers, a trailing colon, and the camel case field names.
   */
  private static final Pattern HEADER       = Pattern.compile("(?im)^[ \\t]*#{1,6}[ \\t]*\\**[ \\t]*(ANSWER|AMBIGUOUS|LOCATION|MAP_?STATEMENT|MAP_?DESCRIPTION)[ \\t]*\\**[ \\t]*:?[ \\t]*$");

  /**
   * An ANSWER header anywhere, not only at the start of a line.
   */
  private static final Pattern ANSWER_ANYWHERE = Pattern.compile("(?i)#{1,6}[ \\t]*\\**[ \\t]*ANSWER[ \\t]*\\**[ \\t]*:?[ \\t]*(?=\\r?\\n|$)");

  private static final Pattern CODE_FENCE   = Pattern.compile("^```[a-zA-Z]*\\s*|\\s*```$");

  @Autowired
  private AppProperties properties;

  @Override
  public String name()
  {
    return NAME;
  }

  @Override
  public String promptGraph(String graphIri)
  {
    return LocationHandles.GRAPH_PLACEHOLDER;
  }

  @Override
  public String generationStep()
  {
    return "5. Write the response in the sections described below.";
  }

  @Override
  public String linkInstructions()
  {
    return """
        Handles instead of URIs:
        Tool results identify objects by a short handle, such as loc:12, instead of a full URI. Never write a full URI for an object. Wherever you need an object's URI, write its handle exactly as the tools returned it, both in your response and in the SPARQL you write (for example: ?structure obj:LocatedIn loc:12 .). The configured named graph is written as <GRAPH>: always write it exactly like that. The application substitutes the real IRIs.

        ALWAYS link your location references:
        You will be given a concrete list of types.  There are two types data in the system: 
        - Concept data - Classification information about different types of concepts.  For instance, types of structures or types of water bodies.
        - Spatial data - The instance data for these types are called Geo-Objects or locations. If your response mentions or otherwise references a specific location (this includes listing the object's code or label, even in a table), you must always wrap that mention in a markdown-formatted link whose target is the location's handle, for example [Structure 2012X](loc:12). Do not link to objects which are not locations.""";
  }

  @Override
  public String outputContract()
  {
    return """
        Your final response uses exactly these five section headers, each on its own line, in this order:

        ### ANSWER
        The answer shown to the user, formatted as markdown. All of the rules for your final response below apply to this section. Do not use ### headers inside the answer.
        ### AMBIGUOUS
        true or false
        ### LOCATION
        The name of the ambiguous location, or the word none.
        ### MAP_STATEMENT
        The mapStatement, or the word none.
        ### MAP_DESCRIPTION
        The mapDescription, or the word none.

        - AMBIGUOUS: true only when the name resolution tool returned more than one plausible match (see the name_resolution rules) and you are asking the user to choose between them. Otherwise false.
        - LOCATION: the name of the ambiguous location. Required when AMBIGUOUS is true. Write none otherwise.
        - MAP_STATEMENT: the mapStatement, when the 'Map Statement' section says to give one. Write none otherwise.
        - MAP_DESCRIPTION: the mapDescription (see the 'Map Statement' section) when there is a mapStatement. Write none otherwise.
        - Write nothing before ### ANSWER and nothing after the MAP_DESCRIPTION section.""";
  }

  @Override
  public String answerName()
  {
    return "the ANSWER section";
  }

  @Override
  public HarnessBedrockModelConfig modelConfig(String modelId)
  {
    return HarnessBedrockModelConfig.builder() //
        .modelId(modelId) //
        .apiFormat(HarnessBedrockApiFormat.CONVERSE_STREAM) //
        .temperature(0f) //
        .maxTokens(MAX_TOKENS) //
        .build();
  }

  @Override
  public LocationHandles handles()
  {
    return new LocationHandles(properties.getSparqlGraph());
  }

  @Override
  public PromptResponse parse(String raw, LocationHandles handles)
  {
    String text = raw == null ? "" : raw.trim();

    PromptResponse response = text.startsWith("{") ? parseJson(text) : null;

    if (response == null)
    {
      response = parseSections(text);
    }

    response.setText(handles.expandMarkdown(response.getText()));
    response.setMapStatement(handles.expandSparql(response.getMapStatement()));

    return response;
  }

  /**
   * Splits the response into its sections. Tolerates a missing ANSWER header
   * (everything before the first header is the answer) and a response with no
   * headers at all (all of it is the answer, and the flags are false).
   */
  /**
   * Where the last ANSWER header starts, or -1 when there is none. Text before
   * it is leaked reasoning, which {@link #parse} drops.
   */
  public static int answerStart(String text)
  {
    if (text == null)
    {
      return -1;
    }

    Matcher answerHeader = ANSWER_ANYWHERE.matcher(text);
    int start = -1;

    while (answerHeader.find())
    {
      start = answerHeader.start();
    }

    return start;
  }

  static PromptResponse parseSections(String text)
  {
    /*
     * gpt-oss sometimes leaks its reasoning before the answer, ending it on the
     * same line as the header: "Now produce final response.### ANSWER". Drop
     * everything before the last ANSWER header, wherever it starts.
     */
    int answerStart = answerStart(text);

    if (answerStart > 0)
    {
      log.warn("Dropping text before the ANSWER section: {}", text.substring(0, answerStart));

      text = text.substring(answerStart);
    }

    Map<String, String> sections = new LinkedHashMap<>();
    Matcher matcher = HEADER.matcher(text);

    String preamble = null;
    String current = null;
    int start = 0;

    while (matcher.find())
    {
      String body = text.substring(start, matcher.start()).trim();

      if (current == null)
      {
        preamble = body;
      }
      else
      {
        sections.putIfAbsent(current, body);
      }

      current = normalize(matcher.group(1));
      start = matcher.end();
    }

    if (current == null)
    {
      /*
       * A reply with no headers that is only a query is a tool call the model
       * wrote out instead of making it, not an answer: fail the attempt so
       * ChatService retries it. A query the user asked for comes inside the
       * ANSWER section, so it never gets here.
       */
      if (LeakedToolCall.isBareSparql(text))
      {
        throw new LeakedToolCallException(text);
      }

      log.warn("Chat response has no section headers; treating all of it as the answer");

      preamble = text;
    }
    else
    {
      sections.putIfAbsent(current, text.substring(start).trim());
    }

    String answer = sections.get(ANSWER);

    if (answer == null || answer.isBlank())
    {
      answer = preamble == null ? "" : preamble;
    }

    PromptResponse response = new PromptResponse();
    response.setText(answer);
    response.setAmbiguous(parseBoolean(sections.get(AMBIGUOUS)));
    response.setLocation(parseOptional(sections.get(LOCATION)));
    response.setMapStatement(parseStatement(sections.get(MAP_STATEMENT)));
    response.setMapDescription(parseDescription(sections.get(MAP_DESCRIPTION)));

    return response;
  }

  private static PromptResponse parseJson(String text)
  {
    try
    {
      PromptResponse response = JsonMapper.shared().readerFor(PromptResponse.class).readValue(text);

      if (response.getText() != null)
      {
        log.warn("Chat response was JSON instead of sections; parsed it as JSON");

        return response;
      }
    }
    catch (Exception e)
    {
      // Not JSON after all: parse it as sections
    }

    return null;
  }

  private static String normalize(String header)
  {
    String name = header.toUpperCase(Locale.ROOT);

    if (name.equals("MAPSTATEMENT"))
    {
      return MAP_STATEMENT;
    }

    if (name.equals("MAPDESCRIPTION"))
    {
      return MAP_DESCRIPTION;
    }

    return name;
  }

  private static Boolean parseBoolean(String value)
  {
    if (value == null)
    {
      return false;
    }

    // First word, ignoring markup around it such as **true**
    String word = value.trim().toLowerCase(Locale.ROOT).replaceAll("^[^a-z]+", "").replaceAll("[^a-z].*$", "");

    return word.equals("true") || word.equals("yes");
  }

  private static String parseOptional(String value)
  {
    if (value == null)
    {
      return null;
    }

    String text = value.trim();

    if (text.isEmpty() || isNone(text))
    {
      return null;
    }

    return text;
  }

  private static boolean isNone(String value)
  {
    return value.toLowerCase(Locale.ROOT).matches("none\\W*|n/a\\W*|null\\W*");
  }

  /**
   * The map description as plain text for a tooltip: links become their
   * labels, and bold and code markers are removed (not underscores, which
   * codes use).
   */
  static String parseDescription(String value)
  {
    String text = parseOptional(value);

    if (text == null)
    {
      return null;
    }

    text = MARKDOWN_LINK.matcher(text).replaceAll("$1");
    text = text.replaceAll("\\*\\*|`", "").replaceAll("\\s+", " ").trim();

    return text.isEmpty() ? null : text;
  }

  private static String parseStatement(String value)
  {
    if (value == null)
    {
      return null;
    }

    String statement = CODE_FENCE.matcher(value.trim()).replaceAll("").trim();

    if (statement.isEmpty() || isNone(statement))
    {
      return null;
    }

    return statement;
  }
}
