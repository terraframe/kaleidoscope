/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.model;

import java.util.List;

import lombok.Data;

@Data
public class Message
{
  /**
   * Content of the message
   */
  private String       content;

  private String       reasoning;

  /**
   * Session if of the conversation
   */
  private String       sessionId;

  /**
   * Flag indicating if the message represents a mappable message
   */
  private Boolean      mappable;

  private Boolean      ambiguous;

  private String       location;

  private List<String> statements;

  /**
   * SPARQL returning the lowest-level objects behind this answer, with
   * geometries, so the user can visually audit the answer on a map. Written by
   * the chat agent, never executed by it.
   */
  private String       mapStatement;

  /**
   * One plain-text sentence saying which locations the map statement shows,
   * such as "Structures at risk under the No Mitigation scenario but not the
   * Combo Plan". The UI shows it as the tooltip of the map button. Null when
   * there is no map statement.
   */
  private String       mapDescription;

  /**
   * A first pass of a report's setup that the report assistant proposed, for
   * the user to apply. Only set on report assistant answers, and only when the
   * assistant proposed one.
   */
  private ReportSelection reportSelection;

}
