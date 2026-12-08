package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.apache.jena.datatypes.xsd.XSDDatatype;
import org.apache.jena.geosparql.implementation.datatype.WKTDatatype;
import org.apache.jena.rdf.model.ResourceFactory;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

public class GraphQueryServiceLiteralTest
{
  @Test
  public void geometryIsReturnedAsText()
  {
    String wkt = "<http://www.opengis.net/def/crs/OGC/1.3/CRS84> POINT(-121.9 37.3)";

    Object value = GraphQueryService.literalValue(ResourceFactory.createTypedLiteral(wkt, WKTDatatype.INSTANCE));

    assertEquals(wkt, value);
    // The parsed geometry object made Jackson recurse until it failed.
    assertEquals("\"" + wkt + "\"", JsonMapper.shared().writeValueAsString(value));
  }

  @Test
  public void numbersBooleansAndStringsKeepTheirType()
  {
    assertEquals(42, GraphQueryService.literalValue(ResourceFactory.createTypedLiteral("42", XSDDatatype.XSDint)));
    assertEquals(Boolean.TRUE, GraphQueryService.literalValue(ResourceFactory.createTypedLiteral("true", XSDDatatype.XSDboolean)));
    assertEquals("Single Family", GraphQueryService.literalValue(ResourceFactory.createPlainLiteral("Single Family")));
    assertEquals(1.5, ((Number) GraphQueryService.literalValue(ResourceFactory.createTypedLiteral("1.5", XSDDatatype.XSDdecimal))).doubleValue());
  }

  @Test
  public void otherTypedValuesAreReturnedAsText()
  {
    assertEquals("2024-01-01", GraphQueryService.literalValue(ResourceFactory.createTypedLiteral("2024-01-01", XSDDatatype.XSDdate)));
  }

  @Test
  public void illFormedLiteralIsReturnedAsText()
  {
    assertEquals("not a number", GraphQueryService.literalValue(ResourceFactory.createTypedLiteral("not a number", XSDDatatype.XSDint)));
  }
}
