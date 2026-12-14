package net.geoprism.geoai.explorer.core.model;

import lombok.Data;

@Data
public class PromptResponse
{
  private String  text;

  private Boolean ambiguous;

  private String  location;

  private String  reasoning;

  private String  mapStatement;

  /**
   * One plain-text sentence saying which locations the mapStatement shows,
   * shown as the tooltip of the map button.
   */
  private String  mapDescription;
}
