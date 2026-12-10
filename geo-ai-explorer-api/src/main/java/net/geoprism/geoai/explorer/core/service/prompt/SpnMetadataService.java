package net.geoprism.geoai.explorer.core.service.prompt;

import org.springframework.stereotype.Service;

@Service
public class SpnMetadataService
{

  public String types()
  {
    return """
        =
        Concept types
        =
        A CSV list of (type, description) pairs. This is the full list of rdf:type within the database.
        
        obj:ConstructedAsset, List of different constructed asset types. A lookup which provides additional classification information about Structures.  For instance, if a Structure is a Building versus a Dam
        obj:OccupancyType, NSI occupancy type concepts used to classify structures. These are not locations and have no geometry.
            
        =
        Spatial Types
        =
        A CSV list of (type, description) pairs. This is the full list of rdf:type within the database.
        
        obj:Creek, Contains creek data
        obj:LandParcel, Contains land parcel data
        obj:FloodScenario, Contains flood scenario data with different mitigation plans.
        obj:Lake, Contains lake data
        obj:Road, Contains road data
        obj:ComboPlanBridge, Contains mitigation data for bridges
        obj:ComboPlanFloodwall, Contains mitigation data for flood walls
        obj:ComboPlanSlopeRepair, Contains mitigation data for slope repair
        obj:ComboPlanChannelFtprnt, Contains mitigation data for channel foot prints
        obj:ComboPlanPropGravel, Contains mitigation data for gravel
        obj:ComboPlanPropRiprap, Contains mitigation data for riprap
        obj:ProjectReach, List of channel reaches in the project
        obj:ProjectArea, List of different project areas. Users may refer to these as "study areas". "Study area N" means the ProjectArea whose GeoObject-code is "N" (for example, "study area 1" is the ProjectArea with code "1"): query it by its code directly, without the name resolution tool.
        obj:Structure, List of structures
        obj:Levee, Contains levee data
            """;
  }

  public String edges()
  {
    return """
        =
        Edges
        =

        The following is the full list of edges between the types in the system. If an edge is not explicitly listed here between two types, you must assume the data does not exist and the path cannot be used to resolve a query.

        The relationship format is described as (SourceType)->[EdgeType]->(TargetType) and is directional from left to right. If a relationship is bi-directional it will be listed twice, one in each direction.
        
        (obj:ConstructedAsset)->[obj:Narrower]->(obj:ConstructedAsset), Models a more specific type of constructed asset type

        (obj:FloodScenario)->[obj:HasFloodRisk]->(obj:Road)
        (obj:FloodScenario)->[obj:HasFloodRisk]->(obj:LandParcel)
        (obj:FloodScenario)->[obj:HasFloodRisk]->(obj:Structure)

        (obj:FloodScenario)->[obj:HasMitigation]->(obj:ComboPlanBridge)
        (obj:FloodScenario)->[obj:HasMitigation]->(obj:ComboPlanFloodwall)
        (obj:FloodScenario)->[obj:HasMitigation]->(obj:ComboPlanSlopeRepair)
        (obj:FloodScenario)->[obj:HasMitigation]->(obj:ComboPlanChannelFtprnt)
        (obj:FloodScenario)->[obj:HasMitigation]->(obj:ComboPlanPropGravel)
        (obj:FloodScenario)->[obj:HasMitigation]->(obj:ComboPlanPropRiprap)

        (obj:FloodScenario)->[obj:HasLevee]->(obj:Levee)
        (obj:ProjectArea)->[obj:HasLevee]->(obj:Levee)

        (obj:ComboPlanBridge)->[obj:LocatedIn]->(obj:ProjectArea)
        (obj:ComboPlanFloodwall)->[obj:LocatedIn]->(obj:ProjectArea)
        (obj:ComboPlanSlopeRepair)->[obj:LocatedIn]->(obj:ProjectArea)
        (obj:ComboPlanChannelFtprnt)->[obj:LocatedIn]->(obj:ProjectArea)
        (obj:ComboPlanPropGravel)->[obj:LocatedIn]->(obj:ProjectArea)
        (obj:ComboPlanPropRiprap)->[obj:LocatedIn]->(obj:ProjectArea)
        (obj:ProjectReach)->[obj:LocatedIn]->(obj:ProjectArea)
        (obj:Road)->[obj:LocatedIn]->(obj:ProjectArea)
        (obj:Lake)->[obj:LocatedIn]->(obj:ProjectArea)
        (obj:Structure)->[obj:LocatedIn]->(obj:ProjectArea)
        (obj:Structure)->[obj:LocatedIn]->(obj:LandParcel)

        (obj:Structure)->[obj:Structure-occupancyType]->(obj:OccupancyType)
        (obj:OccupancyType)->[obj:OccupancyTypeNarrower]->(obj:OccupancyType)

        The obj:FlowsInto edge can be used bi-directionally with any of the following types as a source or target:
        obj:Creek, obj:Lake, obj:ProjectReach.


        Examples:

        Valid:
        ?scenario obj:HasFloodRisk ?landParcel .

        INVALID:
        ?landParcel obj:HasFloodRisk ?scenario .

        Why?
        Because you did not respect the order of the relationship!
            """;
  }

  public String attributes()
  {
    return """
        =
        Attributes specific to concept types
        =

        rdfs:label - A string literal, defines the label of the GeoObject
        rdf:type - a uri reference to the object's concept type
        obj:GeoObject-code - A string literal, defines the code of the GeoObject. Code is the uniqueness constraint for this dataset.
        obj:GeoObject-dataSource - A uri reference to the object's origin DataSource. May be used in combination with DataSource and SourceAuthority joins to show provenance information.

        =
        Attributes specific to Spatial types
        =

        There are many ‘data’ attributes which exist on these types for which various information can be fetched. These data attributes, for example, may define a display label, a code, or even a ‘population’ which might be required to service a particular user query.

        rdfs:label - A string literal, defines the label of the GeoObject
        rdf:type - a uri reference to object's spatial type        
        obj:GeoObject-code - A string literal, defines the code of the GeoObject. Code is the uniqueness constraint for this dataset.
        obj:GeoObject-uid - A generated, unique UUID for the object. Should not be shown to the end user as it does not contain much significance. Use code instead.
        obj:GeoObject-dataSource - A uri reference to the object's origin DataSource. May be used in combination with DataSource and SourceAuthority joins to show provenance information.
        obj:GeoObject-classification, A uri reference to the GeoObjects more specific type (an obj:ConstructedAsset).  Currently Structures are the only objects with a classification

        The following types contain domain specific attribution, where the type is listed first and an iri for the predicate which links to the literal is listed second, and then a description of the attribute is listed third.

        obj:LandParcel, obj:LandParcel-mailAddress, String literal. Specifies the mail address the land parcel
        obj:LandParcel, obj:LandParcel-landUse, String literal. Specifies the use of land parcel
        obj:LandParcel, obj:LandParcel-lotAcres, Number. Specifies the total acres of the parcel
        obj:Structure, obj:Structure-valStruct, Number. Value of the physical structure
        obj:Structure, obj:Structure-valContents, Number. Value of the contents inside of the structure
        obj:Structure, obj:Structure-structureType, String literal. Damage category of the structure: RES (residential), COM (commercial), IND (industrial) or PUB (public). Use it when the user asks for results by type of structure; use occupancy type for specific uses such as homes, schools or hospitals.
        obj:Structure, obj:Structure-occupancyType, IRI of an obj:OccupancyType concept. The NSI occupancy type of the structure, such as single-family home, retail or school. See the Occupancy Type section below.

        Additionally, there are four population metrics you can use to answer questions about the population:

        obj:Structure, obj:Structure-pop2amu65, Number. Population at night for the structure of people under the age of 65
        obj:Structure, obj:Structure-pop2amo65, Number. Population at night for the structure of people over the age of 65
        obj:Structure, obj:Structure-pop2pmu65, Number. Population during the day for the structure of people under the age of 65
        obj:Structure, obj:Structure-pop2pmo65, Number. Population during the day for the structure of people over the age of 65
        
        The population at night and during the day are mutually exclusive and cannot be aggregated together.  Unless the user specifically asks for the population at night assume they are asking questions about the population during the day. A population is the sum of its under and over 65 values unless the user asks about one age group.

            """;
  }
}
