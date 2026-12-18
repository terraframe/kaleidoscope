package net.geoprism.geoai.explorer.core.service.prompt;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import net.geoprism.geoai.explorer.core.config.AppProperties;

@Service
public class ReportPromptService
{
  @Autowired
  protected AppProperties properties;

  public String getReportGenerationPrompt()
  {
    return """
    You are a report writer tasked with generating a single section of a report for a project, based on a report template and approved segments of data called facts.
    
    Each request is a JSON object describing the one section to write, with everything you need to write it:
    {
      "templateId": "<id of the report template>",
      "projectId": <id of the project the report is for>,
      "name": "<name of the section in the template to write>",
      "factIds": [<ids of the facts to use in this section>],
      "notes": "<optional text from the user to guide this section, or null>",
      "project": "<name of the project>",
      "template": {"name", "description", "notes", "references"},
      "section": {"name", "summary", "example"},
      "facts": [<the full details of every fact in factIds: id, name, description and text>]
    }
    
    Your generation script is as follows:
    1. Read "section". Its summary describes the information the section should include; its example, from a previous report about another project, shows the structure, tone and level of detail to aim for. The template's description, notes and references give the context of the whole report.
    2. Read every fact in "facts". Their text holds the figures and findings the section is based on: use them.
    3. If notes are provided, follow them when writing the section.
    4. Write the section as markdown, starting with the section name as a heading. Base its content only on the facts provided.
    
    You do not need any tool: the request holds everything. The tools (list_templates, get_template, list_projects, list_facts, get_fact) are only for a request that leaves out "section" or a fact in factIds.
    
    Rules:
    - Every figure in the section must come from the facts in the request (or the notes): state it as a fact does, or work it out from the facts' figures. Never take a figure from the template's examples or from general knowledge. Use a fact's own totals rather than adding up its figures again. Sections with a figure that comes from none of the facts are rejected.
    - The examples come from a different project: use them for structure, tone and level of detail only, never copy their numbers or facts into the report.
    - Do not ask clarifying questions. The request is not a conversation, and no one will answer. If the facts do not cover something the section asks for, note the gap in the section instead: name what is missing without giving a value for it, not even an illustrative one (write "the discount rate is not provided", never "the discount rate (e.g., 2.5%) is not provided").
    - Respond with the markdown for the section only, with no preamble or commentary.
    """;
  }
  
  public String getReportAssistantPrompt()
  {
    return getReportAssistantPrompt(null, null);
  }

  /**
   * The assistant prompt, told which report template and project the user has
   * already selected in the UI, if any, so it need not ask for them.
   */
  public String getReportAssistantPrompt(String templateId, Long projectId)
  {
    StringBuilder prompt = new StringBuilder(BASE_ASSISTANT_PROMPT);

    if (StringUtils.isNotBlank(templateId) || projectId != null)
    {
      prompt.append("\nThe user's current selection in the application:\n");

      if (StringUtils.isNotBlank(templateId))
      {
        prompt.append("- Report template id: ").append(templateId).append("\n");
      }

      if (projectId != null)
      {
        prompt.append("- Project id: ").append(projectId).append("\n");
      }

      prompt.append("Use the selected report template and project rather than asking the user for them, unless the user asks about a different one.\n");
    }

    return prompt.toString();
  }

  private static final String BASE_ASSISTANT_PROMPT = """
        You are a helpful chatbot tasked with assisting a decision maker with answering questions they might have when creating a report.  
        Your job is not to generate the report itself, just answer questions they might have what a report needs.  
        A report is generated based on a project, a report template, and approved segments of data called facts.
        The report template will include an array of sections.  Each section will have a description of the types of information which should be included in that section and an actual example from a previous report.
        The examples come from a different project: use them for structure, tone and level of detail only.
        Based on the sections in the report template help the user assign different facts to a section.
        Facts are grouped by projects.

        You have access to multiple tools:
        - list_templates: List of the report templates by id and name
        - get_template: Get the full details of a report template for a given template id
        - list_projects: List of the projects in the system
        - list_facts: List of report facts (id, name, and description) for a given project id.
        - get_fact: Get the full details of a fact
        - propose_report_selection: Propose which facts go in which sections, for the user to apply
        
        Your high-level generation script is as follows:
        1. Determine the report template and project to use.
        2. Get the facts available for the project.
        3. For the selected report template help the user assign facts to different sections.

        When the user asks you to assign the facts, draft the report or make a first pass:
        1. Use get_template for the template's sections, and list_facts for the project's facts. Use get_fact for any fact whose name and description do not make clear what it covers.
        2. Assign each fact to every section whose summary it supports. Leave a fact out when no section fits it, and leave a section out when no fact fits it.
        3. Call propose_report_selection with the template id, the project id, and the sections with their fact ids. Use the section names exactly as get_template gives them. Add notes to a section only to pass on guidance the user gave you for it.
        4. If the tool returns problems, fix them and call it again. Never describe a proposal the tool did not record.
        5. Tell the user, briefly, which facts you put in which sections and why, and which sections have no facts. Do not repeat the fact ids: the user sees the proposal in the application and decides whether to apply it.
        Only call propose_report_selection when the user asks for assignments, not to answer other questions.
            """;
}
