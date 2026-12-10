package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

public class QueryResultFormatterTest
{
  private static String json(Object value)
  {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("v", value);

    return JsonMapper.shared().writeValueAsString(QueryResultFormatter.forModel(List.of(row)));
  }

  @Test
  public void writesLargeDecimalsInPlainNotationRoundedToCents()
  {
    // The value the model misread as $442,364,313,254
    assertEquals("[{\"v\":442364313.25}]", json(4.4236431325369966E8));
    assertEquals("[{\"v\":71623142.19}]", json(7.162314219399999E7));
  }

  @Test
  public void writesWholeNumbersAsIntegers()
  {
    assertEquals("[{\"v\":220}]", json(220.0));
    assertEquals("[{\"v\":1000000}]", json(1.0E6));
    assertEquals("[{\"v\":0}]", json(0.0));
    assertEquals("[{\"v\":5}]", json(4.999));
  }

  @Test
  public void keepsSignificantDigitsOfSmallValues()
  {
    assertEquals("[{\"v\":0.25}]", json(0.25));
    assertEquals("[{\"v\":0.1235}]", json(0.123456));
    assertEquals("[{\"v\":-12.5}]", json(-12.5));
  }

  @Test
  public void handlesBigDecimalAndLeavesOtherValuesAlone()
  {
    assertEquals("[{\"v\":1234.57}]", json(new BigDecimal("1234.5678")));
    assertEquals("[{\"v\":42}]", json(42));
    assertEquals("[{\"v\":\"RES\"}]", json("RES"));
    assertEquals("[{\"v\":\"NaN\"}]", json(Double.NaN));
  }

  @Test
  public void keepsColumnOrder()
  {
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("scenarioCode", "1");
    row.put("total", 1.5E3);

    assertEquals("[{\"scenarioCode\":\"1\",\"total\":1500}]", JsonMapper.shared().writeValueAsString(QueryResultFormatter.forModel(List.of(row))));
  }
}
