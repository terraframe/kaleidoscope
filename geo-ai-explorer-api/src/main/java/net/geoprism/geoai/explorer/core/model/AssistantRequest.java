/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.model;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * A turn sent to the report assistant, with what the user has selected in the
 * report setup panel.
 */
@Data
@NoArgsConstructor
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
public class AssistantRequest extends PromptRequest
{
  /**
   * The id of the report template the user has selected, or null if none is
   * selected.
   */
  private String templateId;

  /**
   * The id of the project the user has selected, or null if none is selected.
   */
  private Long   projectId;
}
