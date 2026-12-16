package net.geoprism.geoai.explorer.core.model;

import java.util.Arrays;

import lombok.Getter;

/**
 * The file formats a report can be exported as.
 */
@Getter
public enum ReportFormat
{
  PDF("pdf", "application/pdf"), //
  DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");

  private final String extension;

  private final String contentType;

  ReportFormat(String extension, String contentType)
  {
    this.extension = extension;
    this.contentType = contentType;
  }

  /**
   * The format with the given name, ignoring case.
   */
  public static ReportFormat parse(String name)
  {
    return Arrays.stream(values()) //
        .filter(format -> format.name().equalsIgnoreCase(name)) //
        .findFirst() //
        .orElseThrow(() -> new GenericRestException("Unsupported report format [" + name + "]"));
  }
}
