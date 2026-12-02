/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.model;

import java.util.LinkedList;
import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Sent in the request body rather than the query string so long prompts
 * aren't limited by URL length and don't end up in access logs.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PromptRequest
{
  private String sessionId;

  private String prompt;

  /**
   * The conversation so far, oldest first, as the browser holds it, not
   * including {@link #prompt}. Sent with every turn because AgentCore Memory
   * is disabled and the harness forgets a session once its VM goes idle; see
   * HarnessHistory.
   */
  private List<HistoryMessage> history = new LinkedList<>();
}
