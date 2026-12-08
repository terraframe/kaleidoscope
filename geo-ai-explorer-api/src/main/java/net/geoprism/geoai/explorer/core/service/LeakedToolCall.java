/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import java.util.regex.Pattern;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Recognizes a chat reply that is really a tool call the model wrote out as
 * text, e.g. {"sparql": "PREFIX ..."}.
 *
 * The chat harness runs on openai.gpt-oss-120b. That model occasionally puts
 * a tool call in its ordinary output instead of emitting a structured tool
 * call, so the harness never runs the tool and ends the turn with the tool's
 * arguments as the "answer". The chat agent never legitimately replies with
 * nothing but a JSON object, so such a reply is treated as a failed attempt.
 */
public final class LeakedToolCall
{
  /**
   * The start of an input object for one of the chat agent's tools: the
   * SPARQL query tool ({"sparql": ...}) or the name resolution tool
   * ({"name": ...}). Used when the JSON doesn't parse, e.g. because it was
   * truncated.
   */
  private static final Pattern      TOOL_INPUT_START = Pattern.compile("^\\{\\s*\"(sparql|name)\"\\s*:");

  private static final Pattern      CODE_FENCE       = Pattern.compile("^```[a-zA-Z]*\\s*|\\s*```$");

  private static final ObjectMapper MAPPER           = new ObjectMapper();

  private LeakedToolCall()
  {
  }

  public static boolean isLeakedToolCall(String content)
  {
    if (content == null)
    {
      return false;
    }

    String text = CODE_FENCE.matcher(content.trim()).replaceAll("").trim();

    if (!text.startsWith("{"))
    {
      return false;
    }

    try
    {
      JsonNode node = MAPPER.readTree(text);

      if (node != null && node.isObject())
      {
        return true;
      }
    }
    catch (JacksonException e)
    {
      // Not valid JSON (possibly cut off): fall back to the tool input shape.
    }

    return TOOL_INPUT_START.matcher(text).find();
  }
}
