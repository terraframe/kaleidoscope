/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import java.util.List;

/**
 * The model answered without running any tool, with numbers that come from
 * nowhere: it made them up. See {@link UngroundedNumbers}. ChatService
 * retries the turn when it sees one. A report section with figures none of
 * its facts explain is rejected the same way, and ReportService retries it
 * (see {@link SectionNumbers}).
 */
public class UngroundedNumbersException extends RuntimeException
{
  private static final long  serialVersionUID = 1L;

  private final String       content;

  private final List<String> numbers;

  public UngroundedNumbersException(String content, List<String> numbers)
  {
    super("Chat agent answered without running a tool, with numbers that have no source: " + numbers);
    this.content = content;
    this.numbers = List.copyOf(numbers);
  }

  public UngroundedNumbersException(String message, String content, List<String> numbers)
  {
    super(message);
    this.content = content;
    this.numbers = List.copyOf(numbers);
  }

  public String getContent()
  {
    return content;
  }

  public List<String> getNumbers()
  {
    return numbers;
  }
}
