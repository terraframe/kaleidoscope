package net.geoprism.geoai.explorer.core.service;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import net.geoprism.geoai.explorer.core.model.GenericRestException;
import net.geoprism.geoai.explorer.core.model.ReportFile;
import net.geoprism.geoai.explorer.core.model.ReportFormat;
import net.geoprism.geoai.explorer.core.model.ReportSelection;
import net.geoprism.geoai.explorer.core.model.ReportTemplate;
import net.geoprism.geoai.explorer.core.model.SectionData;
import dev.failsafe.Failsafe;
import dev.failsafe.FailsafeException;
import dev.failsafe.RetryPolicy;

@Service
public class ReportService
{
  private static final Logger log                  = LoggerFactory.getLogger(ReportService.class);

  private static final int    MAX_SECTION_ATTEMPTS = 3;

  @Autowired
  private BedrockService        bedrock;

  @Autowired
  private ReportTemplateService templateService;

  @Autowired
  private PdfService            pdfService;

  @Autowired
  private DocxService           docxService;

  /**
   * Generates every section of the report that has facts assigned to it and
   * returns the finished report as a file of the given format.
   */
  public ReportFile generate(ReportSelection selection, ReportFormat format)
  {
    ReportTemplate template = this.templateService.get(selection.getTemplateId());

    String sessionId = UUID.randomUUID().toString();

    List<String> sections = template.getSections()
        .parallelStream()
        // Only generate sections with facts
        .filter(s -> selection.getSectionFacts().containsKey(s.getName()))
        // Create the section data object
        .map(section -> {
          SectionData data = SectionData.builder() //
              .templateId(selection.getTemplateId()) //
              .projectId(selection.getProjectId()) //
              .name(section.getName()) //
              .factIds(selection.getSectionFacts().get(section.getName())) //
              .notes(selection.getSectionNotes().get(section.getName())) //
              .build();

          return data;
        })
        // Generate the section content
        .map(data -> this.generateSection(sessionId, data))
        // Collecting to a list preserves the template's section order
        .toList();

    String markdown = String.join("\n\n", sections);

    byte[] content = switch (format)
    {
      case PDF -> this.pdfService.fromMarkdown(template.getName(), markdown);
      case DOCX -> this.docxService.fromMarkdown(template.getName(), markdown);
    };

    return new ReportFile(format, content);
  }

  /**
   * Writes one section of a report as markdown. A failed section is retried
   * rather than losing the whole report to one transient failure (a timeout,
   * or a runaway generation). Public so that the LLM evaluation suite can run
   * the section writer exactly as a report does.
   *
   * @param sessionId
   *          shared by every section of one report
   */
  public String generateSection(String sessionId, SectionData data)
  {
    try
    {
      return Failsafe.with(sectionRetryPolicy(data)).get(() -> this.bedrock.report(sessionId, data));
    }
    catch (FailsafeException e)
    {
      // Failsafe wraps checked exceptions: report the original failure
      throw new GenericRestException("Unable to generate a section of the report", e.getCause() != null ? e.getCause() : e);
    }
    catch (Exception e)
    {
      throw new GenericRestException("Unable to generate a section of the report", e);
    }
  }

  private RetryPolicy<String> sectionRetryPolicy(SectionData data)
  {
    return RetryPolicy.<String> builder() //
        .handle(Exception.class) //
        .withMaxAttempts(MAX_SECTION_ATTEMPTS) //
        .withDelay(Duration.ofMillis(250)) //
        .onFailedAttempt(event -> log.warn("Report section '{}' attempt {} failed.", data.getName(), event.getAttemptCount(), event.getLastException())) //
        .build();
  }
}
