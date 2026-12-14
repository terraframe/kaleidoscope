package net.geoprism.geoai.explorer.core.model;

import lombok.Builder;
import lombok.Data;

@Data
@Builder
public class ToolResponse
{
  private String          name;

  private String          text;

  private String          statement;

  /**
   * The report selection the report assistant proposed, checked against the
   * template, project and facts. Only set by propose_report_selection; never
   * sent to the model.
   */
  private ReportSelection reportSelection;
}
