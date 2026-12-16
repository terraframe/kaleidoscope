package net.geoprism.geoai.explorer.core.model;

/**
 * A finished report and the format it was exported as.
 */
public record ReportFile(ReportFormat format, byte[] content)
{
}
