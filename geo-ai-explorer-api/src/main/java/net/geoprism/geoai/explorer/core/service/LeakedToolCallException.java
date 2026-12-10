/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

/**
 * The model wrote a tool call out as text instead of making it, so the reply
 * is the tool's arguments rather than an answer. See {@link LeakedToolCall}.
 * ChatService retries the turn when it sees one.
 */
public class LeakedToolCallException extends RuntimeException
{
  private static final long serialVersionUID = 1L;

  private final String      content;

  public LeakedToolCallException(String content)
  {
    super("Chat agent returned a tool call as text instead of an answer.");
    this.content = content;
  }

  public String getContent()
  {
    return content;
  }
}
