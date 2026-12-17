package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import net.geoprism.geoai.explorer.core.config.TestConfiguration;
import net.geoprism.geoai.explorer.core.entity.Fact;
import net.geoprism.geoai.explorer.core.entity.Project;
import net.geoprism.geoai.explorer.core.mock.MockDataTest;
import net.geoprism.geoai.explorer.core.model.NameResolutionResult;
import net.geoprism.geoai.explorer.core.model.ReportSelection;
import net.geoprism.geoai.explorer.core.model.ToolResponse;
import net.geoprism.geoai.explorer.core.service.search.BasicSearchService;
import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessInlineFunctionConfig;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessTool;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessToolType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@ExtendWith(SpringExtension.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, classes = TestConfiguration.class)
@AutoConfigureMockMvc
public class ToolServiceTest extends MockDataTest
{
  @Autowired
  private ToolService        service;

  @MockitoBean
  private GraphQueryService  queryService;

  @MockitoBean
  private BasicSearchService search;

  @MockitoBean
  private ProjectService     projectService;

  @MockitoBean
  private FactService   snippetService;

  private HarnessInlineFunctionConfig getInlineFunction(HarnessTool tool)
  {
    assertNotNull(tool.config());
    assertNotNull(tool.config().inlineFunction());

    return tool.config().inlineFunction();
  }

  @Test
  public void testGetNameResolutionToolDefinition_NameAndType()
  {
    HarnessTool tool = service.getNameResolutionToolDefinition();

    assertEquals(ToolService.RESOLUTION_TOOL, tool.name());
    assertEquals(HarnessToolType.INLINE_FUNCTION, tool.type());
  }

  @Test
  public void testGetNameResolutionToolDefinition_Description()
  {
    HarnessInlineFunctionConfig function = getInlineFunction(service.getNameResolutionToolDefinition());

    assertEquals("Look up a location by name and return its code and geographic object type. Results whose label equals the name (ignoring case) have exactMatch true and come first.", function.description());
  }

  @Test
  public void testGetNameResolutionToolDefinition_InputSchema()
  {
    Document schema = getInlineFunction(service.getNameResolutionToolDefinition()).inputSchema();

    assertNotNull(schema);
    assertTrue(schema.isMap());

    Map<String, Document> root = schema.asMap();

    assertEquals("object", root.get("type").asString());

    // A "name" string property, and an optional "type"
    Map<String, Document> properties = root.get("properties").asMap();

    assertEquals(2, properties.size());
    assertTrue(properties.containsKey(ToolService.NAME_PARAM));
    assertEquals("string", properties.get(ToolService.TYPE_PARAM).asMap().get("type").asString());

    Map<String, Document> name = properties.get(ToolService.NAME_PARAM).asMap();

    assertEquals("string", name.get("type").asString());
    assertEquals("The location name to look up.", name.get("description").asString());

    // "name" is the only required property
    List<Document> required = root.get("required").asList();

    assertEquals(1, required.size());
    assertEquals(ToolService.NAME_PARAM, required.get(0).asString());
  }

  @Test
  public void testGetNameResolutionToolDefinition_IncludedInPromptDefinitions()
  {
    List<HarnessTool> tools = service.getPromptTools();

    assertTrue(tools.contains(service.getNameResolutionToolDefinition()));
  }

  /*
   * getQueryToolDefinition
   */

  @Test
  public void testGetQueryToolDefinition_NameAndType()
  {
    HarnessTool tool = service.getQueryToolDefinition();

    assertEquals(ToolService.QUERY_TOOL, tool.name());
    assertEquals(HarnessToolType.INLINE_FUNCTION, tool.type());
  }

  @Test
  public void testGetQueryToolDefinition_Description()
  {
    HarnessInlineFunctionConfig function = getInlineFunction(service.getQueryToolDefinition());

    assertEquals("Execute a SPARQL query against the configured RDF graph and return the query results.", function.description());
  }

  @Test
  public void testGetQueryToolDefinition_InputSchema()
  {
    Document schema = getInlineFunction(service.getQueryToolDefinition()).inputSchema();

    assertNotNull(schema);
    assertTrue(schema.isMap());

    Map<String, Document> root = schema.asMap();

    assertEquals("object", root.get("type").asString());

    // A single "sparql" string property
    Map<String, Document> properties = root.get("properties").asMap();

    assertEquals(1, properties.size());
    assertTrue(properties.containsKey(ToolService.SPARQL_PARAM));

    Map<String, Document> sparql = properties.get(ToolService.SPARQL_PARAM).asMap();

    assertEquals("string", sparql.get("type").asString());
    assertEquals("The complete SPARQL query to execute.", sparql.get("description").asString());

    // "sparql" is the only required property
    List<Document> required = root.get("required").asList();

    assertEquals(1, required.size());
    assertEquals(ToolService.SPARQL_PARAM, required.get(0).asString());
  }

  @Test
  public void testGetQueryToolDefinition_IncludedInPromptDefinitions()
  {
    List<HarnessTool> tools = service.getPromptTools();

    assertTrue(tools.contains(service.getQueryToolDefinition()));
  }

  /*
   * getListProjectsToolDefinition
   */

  @Test
  public void testGetListProjectsToolDefinition_NameAndType()
  {
    HarnessTool tool = service.getListProjectsToolDefinition();

    assertEquals(ToolService.LIST_PROJECT_TOOL, tool.name());
    assertEquals(HarnessToolType.INLINE_FUNCTION, tool.type());
  }

  @Test
  public void testGetListProjectsToolDefinition_Description()
  {
    HarnessInlineFunctionConfig function = getInlineFunction(service.getListProjectsToolDefinition());

    assertEquals("Returns a list of project name and id pairings in the system", function.description());
  }

  @Test
  public void testGetListProjectsToolDefinition_InputSchema()
  {
    Document schema = getInlineFunction(service.getListProjectsToolDefinition()).inputSchema();

    assertNotNull(schema);
    assertTrue(schema.isMap());

    Map<String, Document> root = schema.asMap();

    assertEquals("object", root.get("type").asString());

    // Takes no arguments
    assertTrue(root.get("properties").asMap().isEmpty());
    assertTrue(root.get("required").asList().isEmpty());
  }

  /*
   * getListSnippetsToolDefinition
   */

  @Test
  public void testGetListSnippetsToolDefinition_NameAndType()
  {
    HarnessTool tool = service.getListFactsToolDefinition();

    assertEquals(ToolService.LIST_FACTS_TOOL, tool.name());
    assertEquals(HarnessToolType.INLINE_FUNCTION, tool.type());
  }

  @Test
  public void testGetListSnippetsToolDefinition_Description()
  {
    HarnessInlineFunctionConfig function = getInlineFunction(service.getListFactsToolDefinition());

    assertEquals("Returns a list of approved report facts for the a project", function.description());
  }

  @Test
  public void testGetListSnippetsToolDefinition_InputSchema()
  {
    Document schema = getInlineFunction(service.getListFactsToolDefinition()).inputSchema();

    assertNotNull(schema);
    assertTrue(schema.isMap());

    Map<String, Document> root = schema.asMap();

    assertEquals("object", root.get("type").asString());

    // A single "project" integer property
    Map<String, Document> properties = root.get("properties").asMap();

    assertEquals(1, properties.size());
    assertTrue(properties.containsKey(ToolService.PROJECT_PARAM));

    Map<String, Document> project = properties.get(ToolService.PROJECT_PARAM).asMap();

    assertEquals("integer", project.get("type").asString());
    assertEquals("ID of the project", project.get("description").asString());

    // "project" is the only required property
    List<Document> required = root.get("required").asList();

    assertEquals(1, required.size());
    assertEquals(ToolService.PROJECT_PARAM, required.get(0).asString());
  }

  @Test
  public void testToolDefinitions_HaveUniqueNames()
  {
    List<String> names = List.of( //
        service.getQueryToolDefinition().name(), //
        service.getNameResolutionToolDefinition().name(), //
        service.getListProjectsToolDefinition().name(), //
        service.getListFactsToolDefinition().name() //
    );

    assertEquals(names.size(), names.stream().distinct().count(), "Tool names must be unique: " + names);
  }

  /*
   * execute
   */

  @Test
  public void testExecute_QueryTool()
  {
    String statement = "SELECT ?s ?label FROM <https://localhost/graph> WHERE { ?s <http://www.w3.org/2000/01/rdf-schema#label> ?label } LIMIT 2";

    List<Map<String, Object>> results = List.of( //
        Map.of("s", "https://localhost/graph#Structure-1", "label", "Structure 1"), //
        Map.of("s", "https://localhost/graph#Structure-2", "label", "Structure 2") //
    );

    when(queryService.select(statement)).thenReturn(results);

    ObjectNode args = JsonMapper.shared().createObjectNode();
    args.put(ToolService.SPARQL_PARAM, statement);

    ToolResponse response = service.execute(ToolService.QUERY_TOOL, args);

    assertEquals(ToolService.QUERY_TOOL, response.getName());
    assertEquals(statement, response.getStatement());

    // The text is the query results serialized as JSON
    JsonNode text = JsonMapper.shared().readTree(response.getText());

    assertTrue(text.isArray());
    assertEquals(2, text.size());
    assertEquals("https://localhost/graph#Structure-1", text.get(0).get("s").asString());
    assertEquals("Structure 1", text.get(0).get("label").asString());
    assertEquals("https://localhost/graph#Structure-2", text.get(1).get("s").asString());
    assertEquals("Structure 2", text.get(1).get("label").asString());

    verify(queryService).select(statement);
    verifyNoInteractions(search, projectService, snippetService);
  }

  @Test
  public void testExecute_QueryToolCorrectsPrefixes()
  {
    String statement = "PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-schema#> SELECT ?s FROM <https://localhost/graph> WHERE { ?s rdf:type ?t }";
    String corrected = "PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#> SELECT ?s FROM <https://localhost/graph> WHERE { ?s rdf:type ?t }";

    when(queryService.select(corrected)).thenReturn(List.of());

    ObjectNode args = JsonMapper.shared().createObjectNode();
    args.put(ToolService.SPARQL_PARAM, statement);

    ToolResponse response = service.execute(ToolService.QUERY_TOOL, args);

    // The corrected statement is the one that runs and the one recorded.
    assertEquals(corrected, response.getStatement());
    verify(queryService).select(corrected);
  }

  @Test
  public void testExecute_QueryToolRejectsQueryWithoutFrom()
  {
    ObjectNode args = JsonMapper.shared().createObjectNode();
    args.put(ToolService.SPARQL_PARAM, "SELECT ?s WHERE { ?s ?p ?o }");

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> service.execute(ToolService.QUERY_TOOL, args));

    assertEquals(SparqlDataset.MISSING_FROM, e.getMessage());
    verifyNoInteractions(queryService);
  }

  @Test
  public void testExecute_ResolutionTool()
  {
    String name = "849W84F9+M6C-4-5-3-4";

    when(search.nameResolution(anyString(), isNull())).thenReturn(List.of( //
        NameResolutionResult.builder() //
            .uri("https://localhost/graph#Structure-2012X") //
            .type("Structure") //
            .code("2012X") //
            .label(name) //
            .build() //
    ));

    ObjectNode args = JsonMapper.shared().createObjectNode();
    args.put(ToolService.NAME_PARAM, name);

    ToolResponse response = service.execute(ToolService.RESOLUTION_TOOL, args);

    assertEquals(ToolService.RESOLUTION_TOOL, response.getName());
    assertNull(response.getStatement());

    // The text is the resolution results serialized as JSON
    JsonNode text = JsonMapper.shared().readTree(response.getText());

    assertTrue(text.isArray());
    assertEquals(1, text.size());

    JsonNode result = text.get(0);

    assertEquals("https://localhost/graph#Structure-2012X", result.get("uri").asString());
    assertEquals("Structure", result.get("type").asString());
    assertEquals("2012X", result.get("code").asString());
    assertEquals(name, result.get("label").asString());

    verify(search).nameResolution(name, null);
    verifyNoInteractions(queryService, projectService, snippetService);
  }

  @Test
  public void testExecute_ResolutionToolPassesType()
  {
    when(search.nameResolution("Upper Guadalupe River", "ProjectArea")).thenReturn(List.of());

    ObjectNode args = JsonMapper.shared().createObjectNode();
    args.put(ToolService.NAME_PARAM, "Upper Guadalupe River");
    args.put(ToolService.TYPE_PARAM, " ProjectArea ");

    service.execute(ToolService.RESOLUTION_TOOL, args);

    verify(search).nameResolution("Upper Guadalupe River", "ProjectArea");
  }

  @Test
  public void testExecute_ListProjectsTool()
  {
    when(projectService.fetchList()).thenReturn(List.of( //
        createProject(1L, "Project A"), //
        createProject(2L, "Project B") //
    ));

    // The tool takes no arguments
    ObjectNode args = JsonMapper.shared().createObjectNode();

    ToolResponse response = service.execute(ToolService.LIST_PROJECT_TOOL, args);

    assertEquals(ToolService.LIST_PROJECT_TOOL, response.getName());
    assertNull(response.getStatement());

    // The text is the projects serialized as JSON
    JsonNode text = JsonMapper.shared().readTree(response.getText());

    assertTrue(text.isArray());
    assertEquals(2, text.size());
    assertEquals(1L, text.get(0).get("id").asLong());
    assertEquals("Project A", text.get(0).get("name").asString());
    assertEquals(2L, text.get(1).get("id").asLong());
    assertEquals("Project B", text.get(1).get("name").asString());

    verify(projectService).fetchList();
    verifyNoInteractions(queryService, search, snippetService);
  }

  @Test
  public void testGetSectionFacts_TextInOrderWithoutStatements()
  {
    Project project = createProject(5L, "Project A");

    Fact first = createFact(10L, project);
    first.setName("Costs");
    first.setText("Average annual costs: $6.8M");

    Fact second = createFact(11L, project);
    second.setName("Benefits");

    when(snippetService.findById(10L)).thenReturn(Optional.of(first));
    when(snippetService.findById(11L)).thenReturn(Optional.of(second));
    when(snippetService.findById(99L)).thenReturn(Optional.empty());

    List<Map<String, Object>> facts = service.getSectionFacts(List.of(11L, 99L, 10L));

    assertEquals(List.of(11L, 10L), facts.stream().map(f -> f.get("id")).toList());
    assertEquals("Average annual costs: $6.8M", facts.get(1).get("text"));
    assertEquals(List.of("id", "name", "description", "text"), List.copyOf(facts.get(0).keySet()));
    assertTrue(service.getSectionFacts(null).isEmpty());
  }

  @Test
  public void testExecute_ListSnippetsTool()
  {
    Project project = createProject(5L, "Project A");

    Fact first = createFact(10L, project);
    first.setName("Snippet 1");
    first.setDescription("First snippet");

    Fact second = createFact(11L, project);
    second.setName("Snippet 2");
    second.setDescription("Second snippet");

    when(snippetService.fetchListByProject(5L)).thenReturn(List.of(first, second));

    ObjectNode args = JsonMapper.shared().createObjectNode();
    args.put(ToolService.PROJECT_PARAM, 5L);

    ToolResponse response = service.execute(ToolService.LIST_FACTS_TOOL, args);

    assertEquals(ToolService.LIST_FACTS_TOOL, response.getName());
    assertNull(response.getStatement());

    // The text is a JSON array of id/name/description summaries
    JsonNode text = JsonMapper.shared().readTree(response.getText());

    assertTrue(text.isArray());
    assertEquals(2, text.size());

    assertEquals(10L, text.get(0).get("id").asLong());
    assertEquals("Snippet 1", text.get(0).get("name").asString());
    assertEquals("First snippet", text.get(0).get("description").asString());

    assertEquals(11L, text.get(1).get("id").asLong());
    assertEquals("Snippet 2", text.get(1).get("name").asString());
    assertEquals("Second snippet", text.get(1).get("description").asString());

    // Only the summary fields are returned, not the snippet body or its project
    for (JsonNode node : text)
    {
      assertEquals(3, node.size());
      assertFalse(node.has("text"));
      assertFalse(node.has("statements"));
      assertFalse(node.has("project"));
    }

    verify(snippetService).fetchListByProject(5L);
    verifyNoInteractions(queryService, search, projectService);
  }

  @Test
  public void testRequiredArgumentsAreDeclared()
  {
    // A required argument missing from the properties is never sent by the model
    List<HarnessTool> tools = new java.util.ArrayList<>(service.getPromptTools());
    tools.addAll(service.getReportTools());

    for (HarnessTool tool : tools)
    {
      Map<String, Document> schema = tool.config().inlineFunction().inputSchema().asMap();
      Map<String, Document> properties = schema.containsKey("properties") ? schema.get("properties").asMap() : Map.of();

      for (Document required : schema.get("required").asList())
      {
        assertTrue(properties.containsKey(required.asString()), tool.name() + " requires '" + required.asString() + "' but does not declare it");
      }
    }
  }

  private ObjectNode proposal(long project, Object... sections)
  {
    ObjectNode args = JsonMapper.shared().createObjectNode();
    args.put(ToolService.TEMPLATE_PARAM, ReportTemplateService.PLAN_EVAL_234);
    args.put(ToolService.PROJECT_PARAM, project);

    ArrayNode list = args.putArray(ToolService.SECTIONS_PARAM);

    for (Object section : sections)
    {
      list.add(JsonMapper.shared().valueToTree(section));
    }

    return args;
  }

  private void givenProjectWithFacts(long projectId, long... factIds)
  {
    Project project = createProject(projectId, "Project A");

    when(projectService.findById(projectId)).thenReturn(Optional.of(project));
    when(snippetService.fetchListByProject(projectId)).thenReturn(java.util.Arrays.stream(factIds).mapToObj(id -> createFact(id, project)).toList());
  }

  @Test
  public void testGetProposeReportSelectionToolDefinition_IncludedInReportDefinitions()
  {
    assertTrue(service.getReportTools().stream().anyMatch(t -> ToolService.PROPOSE_SELECTION_TOOL.equals(t.name())));
    assertFalse(service.getPromptTools().stream().anyMatch(t -> ToolService.PROPOSE_SELECTION_TOOL.equals(t.name())));
  }

  @Test
  public void testExecute_ProposeReportSelection()
  {
    givenProjectWithFacts(5L, 10L, 11L, 12L);

    // Out of template order, a name in the wrong case, a fact id as a string,
    // a fact in two sections and a repeated fact
    ObjectNode args = proposal(5L, //
        Map.of("name", "Residual Risk and Uncertainty", "facts", List.of(11, 11)), //
        Map.of("name", " evaluation framework ", "facts", List.of(10, "11"), "notes", "Use 2023 price levels."), //
        Map.of("name", "Public Safety and Life Safety", "facts", List.of(), "notes", "Mention the levee."));

    ToolResponse response = service.execute(ToolService.PROPOSE_SELECTION_TOOL, args);

    ReportSelection selection = response.getReportSelection();

    assertNotNull(selection);
    assertEquals(ReportTemplateService.PLAN_EVAL_234, selection.getTemplateId());
    assertEquals(5L, selection.getProjectId());
    assertEquals(List.of("Evaluation Framework", "Residual Risk and Uncertainty"), List.copyOf(selection.getSectionFacts().keySet()));
    assertEquals(List.of(10L, 11L), selection.getSectionFacts().get("Evaluation Framework"));
    assertEquals(List.of(11L), selection.getSectionFacts().get("Residual Risk and Uncertainty"));
    assertEquals(List.of(10L, 11L), selection.getFactIds());
    assertEquals(Map.of("Evaluation Framework", "Use 2023 price levels.", "Public Safety and Life Safety", "Mention the levee."), selection.getSectionNotes());

    assertTrue(response.getText().startsWith("Proposal recorded."), response.getText());
    assertTrue(response.getText().contains("- Evaluation Framework: facts 10, 11"), response.getText());
    assertTrue(response.getText().contains("- Public Safety and Life Safety: notes only"), response.getText());
  }

  @Test
  public void testExecute_ProposeReportSelectionListsEveryProblem()
  {
    givenProjectWithFacts(5L, 10L);

    ObjectNode args = proposal(5L, //
        Map.of("name", "Not A Section", "facts", List.of(10)), //
        Map.of("name", "Evaluation Framework", "facts", List.of(10, 99)));

    ToolInputException e = assertThrows(ToolInputException.class, () -> service.execute(ToolService.PROPOSE_SELECTION_TOOL, args));

    assertTrue(e.getMessage().contains("Unknown section [Not A Section]"), e.getMessage());
    assertTrue(e.getMessage().contains("Evaluation Framework; Benefit-Cost Analysis"), e.getMessage());
    assertTrue(e.getMessage().contains("Fact [99] in section [Evaluation Framework] is not a fact of project 5"), e.getMessage());
  }

  @Test
  public void testExecute_ProposeReportSelectionRejectsUnknownTemplateAndProject()
  {
    ObjectNode args = proposal(7L, Map.of("name", "Evaluation Framework", "facts", List.of(10)));
    args.put(ToolService.TEMPLATE_PARAM, "NOPE");

    ToolInputException e = assertThrows(ToolInputException.class, () -> service.execute(ToolService.PROPOSE_SELECTION_TOOL, args));

    assertTrue(e.getMessage().contains("Unknown template [NOPE]"), e.getMessage());
    assertTrue(e.getMessage().contains("Unknown project [7]"), e.getMessage());
    verifyNoInteractions(snippetService);
  }

  @Test
  public void testExecute_ProposeReportSelectionRejectsAnEmptyProposal()
  {
    givenProjectWithFacts(5L, 10L);

    ToolInputException none = assertThrows(ToolInputException.class, () -> service.execute(ToolService.PROPOSE_SELECTION_TOOL, proposal(5L)));
    assertTrue(none.getMessage().contains("List at least one section"), none.getMessage());

    ToolInputException empty = assertThrows(ToolInputException.class, () -> service.execute(ToolService.PROPOSE_SELECTION_TOOL, proposal(5L, Map.of("name", "Evaluation Framework", "facts", List.of()))));
    assertTrue(empty.getMessage().contains("assigns no facts"), empty.getMessage());
  }
}
