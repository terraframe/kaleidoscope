package net.geoprism.geoai.explorer.core.service.prompt;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "data.usecase", havingValue = "spn", matchIfMissing = true)
public class SpnChatPromptService extends ChatPromptService
{
  @Autowired
  private SpnMetadataService metadata;

  @Override
  protected String build()
  {
    return joinComponents( //
        instructions(), //
        schema(), //
        prefixes(), //
        graphs(), //
        types(), //
        edges(), //
        attributes(), //
        dataSource(), //
        schemaAddendum(), //
        geometries(), //
        mapStatement(), //
        sparqlExamples());
  }

  @Override
  protected String types()
  {
    return this.metadata.types();
  }

  @Override
  protected String edges()
  {
    return this.metadata.edges();
  }

  @Override
  protected String attributes()
  {
    return this.metadata.attributes();
  }

  @Override
  protected String schemaAddendum()
  {
    return joinComponents("""
        =
        Flood Scenario
        =
        There are only two flood scenarios in the database:

        <https://spn.geoprism.net#FloodScenario-1> label'No Mitigation Scenario', code'1'
        <https://spn.geoprism.net#FloodScenario-2> label'Combo Plan Scenario', 'code'2'

        =
        Flood Inundation
        =
        If the user asks 'Which objects are at flood risk', you should start with these relationships:

        (obj:FloodScenario) -> [obj:HasFloodRisk] -> ...

        Structures at flood risk are linked directly to the scenario:
        FloodScenario -> HasFloodRisk -> Structure

        Always use this direct relationship for questions about structures, buildings, homes, people (population) or the value of structures or contents at flood risk. Never find structures at risk through land parcels (FloodScenario -> HasFloodRisk -> LandParcel <- LocatedIn <- Structure). A parcel is at risk when any part of it touches the flood extent, so that path also counts structures that are outside the flood and overstates the results.

        Use FloodScenario -> HasFloodRisk -> LandParcel only for questions about the land parcels themselves, such as the number, acreage or land use of parcels at risk.

        If asked which flood scenarios exist, query obj:FloodScenario and give a mapStatement of them: their geometries are the flood extents.
              """, SharedPrompt.spnOccupancyTypes());
  }

  @Override
  protected List<String> buildExamples()
  {
    List<String> examples = super.buildExamples();

    examples.add(peopleInProjectArea());
    examples.add(singleFamilyHomesAtFloodRisk());
    examples.add(structuresByOccupancyType());
    examples.add(mapStatementExample());

    return examples;
  }

  protected String mapStatementExample()
  {
    return """
        =
        Map statement example
        =

        Q: How many land parcels are at risk under the No Mitigation scenario?

        Executed query. It only counts, so it fetches no geometries:

        PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
        PREFIX obj: <%1$s>

        SELECT (COUNT(DISTINCT ?parcel) AS ?parcelCount)
        FROM <%2$s>
        WHERE {
          ?scenario rdf:type obj:FloodScenario .
          ?scenario obj:GeoObject-code "1" .
          ?scenario obj:HasFloodRisk ?parcel .
          ?parcel rdf:type obj:LandParcel .
        }

        mapStatement. It returns the land parcels that were counted, with their geometries and attributes, so the user can audit the count on a map:

        PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
        PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
        PREFIX geo: <http://www.opengis.net/ont/geosparql#>
        PREFIX obj: <%1$s>

        SELECT DISTINCT ?uri ?type ?code ?label ?wkt ?landUse ?lotAcres ?mailAddress
        FROM <%2$s>
        WHERE {
          ?scenario rdf:type obj:FloodScenario .
          ?scenario obj:GeoObject-code "1" .
          ?scenario obj:HasFloodRisk ?uri .
          ?uri rdf:type obj:LandParcel .
          ?uri obj:GeoObject-code ?code .
          ?uri rdfs:label ?label .
          BIND("LandParcel" AS ?type)
          OPTIONAL { ?uri obj:LandParcel-landUse ?landUse . }
          OPTIONAL { ?uri obj:LandParcel-lotAcres ?lotAcres . }
          OPTIONAL { ?uri obj:LandParcel-mailAddress ?mailAddress . }
          OPTIONAL {
            ?uri geo:hasGeometry ?geometry .
            ?geometry geo:asWKT ?wkt .
          }
        }

        Likewise, for "How many people are in the project area with a code of "1"?" the mapStatement returns the obj:Structure objects whose populations were summed, selecting both pop2pm values.

        For "What is the structure value at risk in each flood scenario?" the mapStatement returns the structures at risk in both scenarios. For "Compare and contrast the population at risk for the different flood scenarios" it returns only the structures at risk in one scenario but not the other. Test each scenario in its own EXISTS:

        PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
        PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
        PREFIX geo: <http://www.opengis.net/ont/geosparql#>
        PREFIX obj: <%1$s>

        SELECT DISTINCT ?uri ?type ?code ?label ?wkt ?under65 ?over65
        FROM <%2$s>
        WHERE {
          ?uri rdf:type obj:Structure .
          BIND(EXISTS { ?a rdf:type obj:FloodScenario ; obj:GeoObject-code "1" ; obj:HasFloodRisk ?uri } AS ?in1)
          BIND(EXISTS { ?b rdf:type obj:FloodScenario ; obj:GeoObject-code "2" ; obj:HasFloodRisk ?uri } AS ?in2)
          FILTER(?in1 != ?in2)
          ?uri obj:GeoObject-code ?code .
          ?uri rdfs:label ?label .
          BIND("Structure" AS ?type)
          OPTIONAL { ?uri obj:Structure-pop2pmu65 ?under65 . }
          OPTIONAL { ?uri obj:Structure-pop2pmo65 ?over65 . }
          OPTIONAL {
            ?uri geo:hasGeometry ?geometry .
            ?geometry geo:asWKT ?wkt .
          }
        }
        """;
  }

  protected String singleFamilyHomesAtFloodRisk()
  {
    return """
        =
        How many single-family homes are at flood risk in the no mitigation scenario?
        =

        PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
        PREFIX obj: <%1$s>

        SELECT (COUNT(DISTINCT ?structure) as ?totalHomes)
        FROM <%2$s>
        WHERE {
          ?scenario rdf:type obj:FloodScenario .
          ?scenario obj:GeoObject-code "1" .
          ?scenario obj:HasFloodRisk ?structure .
          ?structure rdf:type obj:Structure .
          ?structure obj:Structure-occupancyType ?occupancyType .
          obj:OccupancyType-RES1 obj:OccupancyTypeNarrower* ?occupancyType .
        }
        """;
  }

  protected String structuresByOccupancyType()
  {
    return """
        =
        What kinds of buildings are in the project area with a code of "1"?
        =

        PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
        PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
        PREFIX obj: <%1$s>

        SELECT ?occupancyTypeLabel (COUNT(DISTINCT ?structure) as ?totalStructures)
        FROM <%2$s>
        WHERE {
          ?projectArea rdf:type obj:ProjectArea .
          ?projectArea obj:GeoObject-code "1" .
          ?structure obj:LocatedIn ?projectArea .
          ?structure rdf:type obj:Structure .
          ?structure obj:Structure-occupancyType ?occupancyType .
          ?occupancyType rdfs:label ?occupancyTypeLabel .
        }
        GROUP BY ?occupancyTypeLabel
        ORDER BY DESC(?totalStructures)
        """;
  }

  protected String peopleInProjectArea()
  {
    return """
        =
        How many people are in the project area with a code of "1"?
        =

        PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
        PREFIX rdfs: <http://www.w3.org/2000/01/rdf-schema#>
        PREFIX obj: <%1$s>

        SELECT (SUM(?under65 + ?over65) as ?totalPopulation)
        FROM <%2$s>
        WHERE {
          SELECT ?structure (COALESCE(SAMPLE(?u0), 0) AS ?under65) (COALESCE(SAMPLE(?o0), 0) AS ?over65)
          WHERE {
            ?projectArea rdf:type obj:ProjectArea .
            ?projectArea obj:GeoObject-code "1" .
            ?structure obj:LocatedIn ?projectArea .
            OPTIONAL { ?structure obj:Structure-pop2pmu65 ?u0 . }
            OPTIONAL { ?structure obj:Structure-pop2pmo65 ?o0 . }
          }
          GROUP BY ?structure
        }
        """;
  }
}
