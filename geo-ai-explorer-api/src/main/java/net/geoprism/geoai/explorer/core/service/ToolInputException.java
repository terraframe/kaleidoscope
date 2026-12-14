/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

/**
 * A tool call the model got wrong, such as a fact id that does not exist. The
 * message is sent back to the model as the tool's result, so it should say
 * what to fix. Unlike other tool failures, it is expected and not logged as an
 * error.
 */
public class ToolInputException extends RuntimeException
{
  private static final long serialVersionUID = 1L;

  public ToolInputException(String message)
  {
    super(message);
  }
}
