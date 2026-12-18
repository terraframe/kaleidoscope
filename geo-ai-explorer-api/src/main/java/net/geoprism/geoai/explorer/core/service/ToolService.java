package net.geoprism.geoai.explorer.core.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import net.geoprism.geoai.explorer.core.entity.Fact;
import net.geoprism.geoai.explorer.core.entity.Project;
import net.geoprism.geoai.explorer.core.model.NameResolutionResult;
import net.geoprism.geoai.explorer.core.model.ReportSelection;
import net.geoprism.geoai.explorer.core.model.ReportTemplate;
import net.geoprism.geoai.explorer.core.model.Section;
import net.geoprism.geoai.explorer.core.model.ToolResponse;
import net.geoprism.geoai.explorer.core.service.search.BasicSearchService;
import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessTool;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessToolType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
public class ToolService
{
  private static final Logger   log                 = LoggerFactory.getLogger(ToolService.class);

  public static final String    QUERY_TOOL          = "query";

  public static final String    RESOLUTION_TOOL     = "name_resolution";

  public static final String    LIST_PROJECT_TOOL   = "list_projects";

  public static final String    LIST_TEMPLATES_TOOL = "list_templates";

  public static final String    GET_TEMPLATE_TOOL   = "get_template";

  public static final String    LIST_FACTS_TOOL     = "list_facts";

  public static final String    GET_FACTS_TOOL      = "get_fact";

  public static final String    PROPOSE_SELECTION_TOOL = "propose_report_selection";

  public static final String    SPARQL_PARAM        = "sparql";

  public static final String    NAME_PARAM          = "name";

  public static final String    TYPE_PARAM          = "type";

  public static final String    PROJECT_PARAM       = "project";

  public static final String    FACT_PARAM          = "fact";

  public static final String    TEMPLATE_PARAM      = "template";

  public static final String    SECTIONS_PARAM      = "sections";

  public static final String    FACTS_PARAM         = "facts";

  public static final String    NOTES_PARAM         = "notes";

  @Autowired
  private GraphQueryService     queryService;

  @Autowired
  private SparqlPrefixes        prefixes;

  @Autowired
  private BasicSearchService    search;

  @Autowired
  private ProjectService        projectService;

  @Autowired
  private FactService           factService;

  @Autowired
  private ReportTemplateService templateService;

  public HarnessTool getNameResolutionToolDefinition()
  {
    Document nameResolutionSchema = Document.mapBuilder() //
        .putString("type", "object") //
        .putDocument("properties", Document.mapBuilder() //
            .putDocument(NAME_PARAM, Document.mapBuilder() //
                .putString("type", "string") //
                .putString("description", "The location name to look up.") //
                .build()) //
            .putDocument(TYPE_PARAM, Document.mapBuilder() //
                .putString("type", "string") //
                .putString("description", "Optional. Only return objects of this type, given as its local name from the schema, for example ProjectArea or Creek. Use it when the user said what kind of object they mean.") //
                .build()) //
            .build()) //
        .putList("required", List.of(Document.fromString(NAME_PARAM))) //
        .build();

    HarnessTool tool = HarnessTool.builder() //
        .type(HarnessToolType.INLINE_FUNCTION) //
        .name(RESOLUTION_TOOL) //
        .config(config -> config.inlineFunction(function -> function //
            .description("Look up a location by name and return its code and geographic object type. Results whose label equals the name (ignoring case) have exactMatch true and come first.") //
            .inputSchema(nameResolutionSchema))) //
        .build();
    return tool;
  }

  public HarnessTool getQueryToolDefinition()
  {
    Document sparqlSchema = Document.mapBuilder() //
        .putString("type", "object") //
        .putDocument("properties", Document.mapBuilder() //
            .putDocument(SPARQL_PARAM, Document.mapBuilder() //
                .putString("type", "string") //
                .putString("description", "The complete SPARQL query to execute.") //
                .build()) //
            .build()) //
        .putList("required", List.of(Document.fromString(SPARQL_PARAM))) //
        .build();

    HarnessTool tool = HarnessTool.builder() //
        .type(HarnessToolType.INLINE_FUNCTION) //
        .name(QUERY_TOOL) //
        .config(config -> config.inlineFunction(function -> function //
            .description("Execute a SPARQL query against the configured RDF graph and return the query results.") //
            .inputSchema(sparqlSchema))) //
        .build();
    return tool;
  }

  public HarnessTool getListProjectsToolDefinition()
  {
    Document sparqlSchema = Document.mapBuilder() //
        .putString("type", "object") //
        .putDocument("properties", Document.mapBuilder() //
            .build()) //
        .putList("required", List.of()) //
        .build();

    HarnessTool tool = HarnessTool.builder() //
        .type(HarnessToolType.INLINE_FUNCTION) //
        .name(LIST_PROJECT_TOOL) //
        .config(config -> config.inlineFunction(function -> function //
            .description("Returns a list of project name and id pairings in the system") //
            .inputSchema(sparqlSchema))) //
        .build();
    return tool;
  }

  public HarnessTool getListFactsToolDefinition()
  {
    Document sparqlSchema = Document.mapBuilder() //
        .putString("type", "object") //
        .putDocument("properties", Document.mapBuilder() //
            .putDocument(PROJECT_PARAM, Document.mapBuilder() //
                .putString("type", "integer") //
                .putString("description", "ID of the project") //
                .build()) //
            .build()) //
        .putList("required", List.of(Document.fromString(PROJECT_PARAM))) //
        .build();

    HarnessTool tool = HarnessTool.builder() //
        .type(HarnessToolType.INLINE_FUNCTION) //
        .name(LIST_FACTS_TOOL) //
        .config(config -> config.inlineFunction(function -> function //
            .description("Returns a list of approved report facts for the a project") //
            .inputSchema(sparqlSchema))) //
        .build();
    return tool;
  }

  public HarnessTool getListTemplateToolDefinition()
  {
    Document sparqlSchema = Document.mapBuilder() //
        .putString("type", "object") //
        .putDocument("properties", Document.mapBuilder() //
            .build()) //
        .putList("required", List.of()) //
        .build();

    HarnessTool tool = HarnessTool.builder() //
        .type(HarnessToolType.INLINE_FUNCTION) //
        .name(LIST_TEMPLATES_TOOL) //
        .config(config -> config.inlineFunction(function -> function //
            .description("Returns a list of template names and ids") //
            .inputSchema(sparqlSchema))) //
        .build();
    return tool;
  }

  public HarnessTool getGetDiscoveryFactDefinition()
  {
    Document sparqlSchema = Document.mapBuilder() //
        .putString("type", "object") //
        .putDocument("properties", Document.mapBuilder() //
            .putDocument(FACT_PARAM, Document.mapBuilder() //
                .putString("type", "integer") //
                .putString("description", "ID of the fact") //
                .build()) //
            .build()) //
        .putList("required", List.of(Document.fromString(FACT_PARAM))) //
        .build();

    HarnessTool tool = HarnessTool.builder() //
        .type(HarnessToolType.INLINE_FUNCTION) //
        .name(GET_FACTS_TOOL) //
        .config(config -> config.inlineFunction(function -> function //
            .description("Returns a JSON serialized fact for the given id") //
            .inputSchema(sparqlSchema))) //
        .build();
    return tool;
  }

  public HarnessTool getGetTemplateToolDefinition()
  {
    Document sparqlSchema = Document.mapBuilder() //
        .putString("type", "object") //
        .putDocument("properties", Document.mapBuilder() //
            .putDocument(TEMPLATE_PARAM, Document.mapBuilder() //
                .putString("type", "string") //
                .putString("description", "ID of the report template") //
                .build()) //
            .build()) //
        .putList("required", List.of(Document.fromString(TEMPLATE_PARAM))) //
        .build();

    HarnessTool tool = HarnessTool.builder() //
        .type(HarnessToolType.INLINE_FUNCTION) //
        .name(GET_TEMPLATE_TOOL) //
        .config(config -> config.inlineFunction(function -> function //
            .description("Return a JSON report template by id") //
            .inputSchema(sparqlSchema))) //
        .build();
    return tool;
  }

  public HarnessTool getProposeReportSelectionToolDefinition()
  {
    Document sectionSchema = Document.mapBuilder() //
        .putString("type", "object") //
        .putDocument("properties", Document.mapBuilder() //
            .putDocument(NAME_PARAM, Document.mapBuilder() //
                .putString("type", "string") //
                .putString("description", "The name of a section of the template, exactly as get_template gives it.") //
                .build()) //
            .putDocument(FACTS_PARAM, Document.mapBuilder() //
                .putString("type", "array") //
                .putDocument("items", Document.mapBuilder().putString("type", "integer").build()) //
                .putString("description", "The ids of the project's facts to use in this section. A fact may be in several sections.") //
                .build()) //
            .putDocument(NOTES_PARAM, Document.mapBuilder() //
                .putString("type", "string") //
                .putString("description", "Optional. Guidance for the writer of this section, such as what to emphasize or a gap the facts leave.") //
                .build()) //
            .build()) //
        .putList("required", List.of(Document.fromString(NAME_PARAM), Document.fromString(FACTS_PARAM))) //
        .build();

    Document schema = Document.mapBuilder() //
        .putString("type", "object") //
        .putDocument("properties", Document.mapBuilder() //
            .putDocument(TEMPLATE_PARAM, Document.mapBuilder() //
                .putString("type", "string") //
                .putString("description", "ID of the report template") //
                .build()) //
            .putDocument(PROJECT_PARAM, Document.mapBuilder() //
                .putString("type", "integer") //
                .putString("description", "ID of the project") //
                .build()) //
            .putDocument(SECTIONS_PARAM, Document.mapBuilder() //
                .putString("type", "array") //
                .putDocument("items", sectionSchema) //
                .putString("description", "The sections to fill, each with the facts assigned to it. Leave out sections no fact applies to.") //
                .build()) //
            .build()) //
        .putList("required", List.of(Document.fromString(TEMPLATE_PARAM), Document.fromString(PROJECT_PARAM), Document.fromString(SECTIONS_PARAM))) //
        .build();

    return HarnessTool.builder() //
        .type(HarnessToolType.INLINE_FUNCTION) //
        .name(PROPOSE_SELECTION_TOOL) //
        .config(config -> config.inlineFunction(function -> function //
            .description("Propose a first pass of the report's setup: which of the project's facts go in which section of the template. The proposal is checked and shown to the user, who decides whether to apply it. Returns what was recorded, or the problems to fix.") //
            .inputSchema(schema))) //
        .build();
  }

  public List<HarnessTool> getPromptTools()
  {
    List<HarnessTool> tools = new LinkedList<>();

    tools.add(getQueryToolDefinition());
    tools.add(getNameResolutionToolDefinition());

    return tools;
  }

  /**
   * The facts a report section is written from, as the section writer is
   * given them up front: id, name, description and text, in the order given.
   * Ids that name no fact are left out. Their SPARQL is left out too: the
   * writer works from the text.
   */
  public List<Map<String, Object>> getSectionFacts(List<Long> ids)
  {
    List<Map<String, Object>> facts = new ArrayList<>();

    for (Long id : ids == null ? List.<Long> of() : ids)
    {
      this.factService.findById(id).ifPresent(fact -> {
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("id", fact.getId());
        dto.put("name", fact.getName());
        dto.put("description", fact.getDescription());
        dto.put("text", fact.getText());

        facts.add(dto);
      });
    }

    return facts;
  }

  public List<HarnessTool> getReportTools()
  {
    List<HarnessTool> tools = new LinkedList<>();

    tools.add(getListProjectsToolDefinition());
    tools.add(getListTemplateToolDefinition());
    tools.add(getGetTemplateToolDefinition());
    tools.add(getListFactsToolDefinition());
    tools.add(getGetDiscoveryFactDefinition());
    tools.add(getProposeReportSelectionToolDefinition());

    return tools;
  }

  public ToolResponse execute(String toolName, JsonNode argsNode)
  {
    log.info("Executing tool - " + toolName);

    if (QUERY_TOOL.equals(toolName))
    {
      String statement = prefixes.correct(argsNode.get(SPARQL_PARAM).asString(""));

      SparqlDataset.require(statement);

      // TODO: Handle size limit
      List<Map<String, Object>> results = this.queryService.select(statement);

      return ToolResponse.builder() //
          .name(toolName) //
          .statement(statement) //
          .text(JsonMapper.shared().writeValueAsString(QueryResultFormatter.forModel(results))) //
          .build();
    }
    else if (RESOLUTION_TOOL.equals(toolName))
    {
      String name = argsNode.get(NAME_PARAM).asString("");
      String type = argsNode.hasNonNull(TYPE_PARAM) ? argsNode.get(TYPE_PARAM).asString("") : null;

      List<NameResolutionResult> results = this.search.nameResolution(name, StringUtils.isBlank(type) ? null : type.trim());

      return ToolResponse.builder() //
          .name(toolName) //
          .text(JsonMapper.shared().writeValueAsString(results)) //
          .build();
    }
    else if (LIST_PROJECT_TOOL.equals(toolName))
    {
      List<Project> projects = this.projectService.fetchList();

      return ToolResponse.builder() //
          .name(toolName) //
          .text(JsonMapper.shared().writeValueAsString(projects)) //
          .build();
    }
    else if (LIST_FACTS_TOOL.equals(toolName))
    {
      long projectId = argsNode.get(PROJECT_PARAM).asLong(-1);

      List<Map<String, Object>> discoveries = this.factService.fetchListByProject(projectId).stream().map(s -> {
        Map<String, Object> dto = Map.of( //
            "id", s.getId(), //
            "name", s.getName(), //
            "description", s.getDescription() //
        );

        return dto;
      }).toList();

      return ToolResponse.builder() //
          .name(toolName) //
          .text(JsonMapper.shared().writeValueAsString(discoveries)) //
          .build();
    }
    else if (GET_FACTS_TOOL.equals(toolName))
    {
      long id = argsNode.get(FACT_PARAM).asLong(-1);

      Fact discovery = this.factService.findById(id).orElseThrow();

      return ToolResponse.builder() //
          .name(toolName) //
          .text(JsonMapper.shared().writeValueAsString(discovery)) //
          .build();
    }
    else if (LIST_TEMPLATES_TOOL.equals(toolName))
    {
      List<Map<String, Object>> templates = this.templateService.getAll().stream().map(s -> {
        Map<String, Object> dto = Map.of( //
            "id", s.getId(), //
            "name", s.getName() //
        );

        return dto;
      }).toList();

      return ToolResponse.builder() //
          .name(toolName) //
          .text(JsonMapper.shared().writeValueAsString(templates)) //
          .build();
    }
    else if (GET_TEMPLATE_TOOL.equals(toolName))
    {
      String templateId = argsNode.get(TEMPLATE_PARAM).asString("");

      if (StringUtils.isNotBlank(templateId))
      {
        ReportTemplate template = this.templateService.get(templateId);

        return ToolResponse.builder() //
            .name(toolName) //
            .text(JsonMapper.shared().writeValueAsString(template)) //
            .build();
      }
    }

    else if (PROPOSE_SELECTION_TOOL.equals(toolName))
    {
      ReportSelection selection = proposeReportSelection(argsNode);

      return ToolResponse.builder() //
          .name(toolName) //
          .text(describeProposal(selection)) //
          .reportSelection(selection) //
          .build();
    }

    throw new UnsupportedOperationException("Unknown tool request [" + toolName + "]");
  }

  /**
   * Checks a proposed report setup against the template, the project and its
   * facts, and builds the selection from it. Section names are matched
   * ignoring case and surrounding space, and are stored as the template spells
   * them.
   *
   * @throws ToolInputException listing every problem, for the model to fix
   */
  ReportSelection proposeReportSelection(JsonNode args)
  {
    String templateId = text(args.get(TEMPLATE_PARAM));
    ReportTemplate template = templateId == null ? null : this.templateService.get(templateId);

    Long projectId = id(args.get(PROJECT_PARAM));
    boolean projectExists = projectId != null && this.projectService.findById(projectId).isPresent();

    List<String> problems = new ArrayList<>();

    if (template == null)
    {
      problems.add("Unknown template [" + templateId + "]. Use list_templates for the template ids.");
    }

    if (!projectExists)
    {
      problems.add("Unknown project [" + args.get(PROJECT_PARAM) + "]. Use list_projects for the project ids.");
    }

    if (!problems.isEmpty())
    {
      throw rejected(problems);
    }

    Set<Long> projectFacts = this.factService.fetchListByProject(projectId).stream().map(Fact::getId).collect(Collectors.toSet());

    Map<String, String> sectionNames = new LinkedHashMap<>();
    template.getSections().forEach(section -> sectionNames.put(normalize(section.getName()), section.getName()));

    Map<String, Set<Long>> sectionFacts = new LinkedHashMap<>();
    Map<String, String> sectionNotes = new LinkedHashMap<>();

    JsonNode sections = args.get(SECTIONS_PARAM);

    if (sections == null || !sections.isArray() || sections.isEmpty())
    {
      problems.add("List at least one section in \"" + SECTIONS_PARAM + "\".");
    }
    else
    {
      for (JsonNode section : sections)
      {
        String given = text(section.get(NAME_PARAM));
        String name = given == null ? null : sectionNames.get(normalize(given));

        if (name == null)
        {
          problems.add("Unknown section [" + given + "]. The sections of template " + template.getId() + " are: " + String.join("; ", sectionNames.values()) + ".");
          continue;
        }

        Set<Long> facts = sectionFacts.computeIfAbsent(name, k -> new LinkedHashSet<>());
        JsonNode factIds = section.get(FACTS_PARAM);

        if (factIds != null && factIds.isArray())
        {
          for (JsonNode factId : factIds)
          {
            Long id = id(factId);

            if (id != null && projectFacts.contains(id))
            {
              facts.add(id);
            }
            else
            {
              problems.add("Fact [" + factId + "] in section [" + name + "] is not a fact of project " + projectId + ". Use list_facts for the project's fact ids.");
            }
          }
        }

        String notes = text(section.get(NOTES_PARAM));

        if (notes != null)
        {
          sectionNotes.merge(name, notes, (a, b) -> a + "\n\n" + b);
        }
      }
    }

    if (problems.isEmpty() && sectionFacts.values().stream().allMatch(Set::isEmpty) && sectionNotes.isEmpty())
    {
      problems.add("The proposal assigns no facts to any section.");
    }

    if (!problems.isEmpty())
    {
      throw rejected(problems);
    }

    // In the template's order, which is how the report setup panel lists them
    ReportSelection selection = ReportSelection.builder().templateId(template.getId()).projectId(projectId).build();
    Set<Long> allFacts = new LinkedHashSet<>();

    for (Section section : template.getSections())
    {
      Set<Long> facts = sectionFacts.get(section.getName());

      if (facts != null && !facts.isEmpty())
      {
        selection.getSectionFacts().put(section.getName(), new ArrayList<>(facts));
        allFacts.addAll(facts);
      }

      if (sectionNotes.containsKey(section.getName()))
      {
        selection.getSectionNotes().put(section.getName(), sectionNotes.get(section.getName()));
      }
    }

    selection.getFactIds().addAll(allFacts);

    return selection;
  }

  private static String describeProposal(ReportSelection selection)
  {
    StringBuilder text = new StringBuilder("Proposal recorded. Under your reply the user will see a button that replaces their report setup with it:\n");

    selection.getSectionFacts().forEach((name, facts) -> text.append("- ").append(name).append(": facts ").append(facts.stream().map(String::valueOf).collect(Collectors.joining(", "))).append("\n"));

    selection.getSectionNotes().keySet().stream() //
        .filter(name -> !selection.getSectionFacts().containsKey(name)) //
        .forEach(name -> text.append("- ").append(name).append(": notes only\n"));

    text.append("Now tell the user, briefly, which facts you put in which sections and why, and which sections have no facts.");

    return text.toString();
  }

  private static ToolInputException rejected(List<String> problems)
  {
    return new ToolInputException("The proposal was not recorded. Fix these problems, then call " + PROPOSE_SELECTION_TOOL + " again with the whole proposal:\n- " + String.join("\n- ", problems));
  }

  private static String normalize(String name)
  {
    return name.trim().toLowerCase(Locale.ROOT);
  }

  /**
   * The node's text, trimmed, or null when it is missing or blank.
   */
  private static String text(JsonNode node)
  {
    if (node == null || node.isNull())
    {
      return null;
    }

    return StringUtils.trimToNull(node.asString(""));
  }

  /**
   * An id the model sent as a number, or as a string of digits.
   */
  private static Long id(JsonNode node)
  {
    if (node == null || node.isNull())
    {
      return null;
    }

    if (node.isIntegralNumber())
    {
      return node.asLong();
    }

    String text = node.asString("").trim();

    return text.matches("\\d{1,18}") ? Long.valueOf(text) : null;
  }

}
