package net.geoprism.geoai.explorer.eval.check;

import java.util.regex.Pattern;

import net.geoprism.geoai.explorer.core.service.LeakedToolCall;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Recognises an answer that is really a tool call written out as text, e.g.
 * {@code {"sparql": "PREFIX ..."}}, or a bare SPARQL query, instead of the
 * result of running it.
 *
 * Builds on {@link LeakedToolCall}, the check {@code ChatService} retries on,
 * which covers both the JSON and the bare-query case.
 */
public final class LeakedToolCallDetector
{
  /**
   * The start of an input object for one of the chat agent's tools. Used when
   * the JSON doesn't parse, e.g. because it was cut off.
   */
  private static final Pattern TOOL_INPUT_START = Pattern.compile("^\\{\\s*\"(sparql|name)\"\\s*:");

  private static final Pattern CODE_FENCE       = Pattern.compile("^```[a-zA-Z]*\\s*|\\s*```$");

  private LeakedToolCallDetector()
  {
  }

  /**
   * True when the answer is tool input rather than a result. This is
   * {@link LeakedToolCall}, the check ChatService retries on, so the suite
   * and production agree.
   */
  public static boolean isLeakedToolCall(String content)
  {
    return LeakedToolCall.isLeakedToolCall(content);
  }

  /**
   * Stricter than {@link #isLeakedToolCall}, for raw structured output, which
   * is always a JSON object: true only for the input of one of the chat
   * agent's tools (an object whose only keys are {@code sparql} or
   * {@code name}) or a bare SPARQL query.
   */
  public static boolean isToolInput(String raw)
  {
    if (raw == null)
    {
      return false;
    }

    String text = CODE_FENCE.matcher(raw.trim()).replaceAll("").trim();

    if (LeakedToolCall.isBareSparql(text))
    {
      return true;
    }

    try
    {
      JsonNode node = JsonMapper.shared().readTree(text);

      return node != null && node.isObject() && !node.isEmpty() && node.propertyNames().stream().allMatch(key -> key.equals("sparql") || key.equals("name"));
    }
    catch (JacksonException e)
    {
      return TOOL_INPUT_START.matcher(text).find();
    }
  }
}
