/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Prepares query results for the model. Decimal values are serialized by
 * default in Java's scientific notation (4.4236431325369966E8), which the
 * model misreads, for example as $442,364,313,254 instead of $442,364,313.25.
 * This writes every decimal in plain notation, rounded to what an answer
 * needs: whole numbers as integers, values of 1 or more to 2 decimal places
 * and smaller values to 4 significant digits.
 */
public final class QueryResultFormatter
{
  private static final MathContext SMALL_VALUE_PRECISION = new MathContext(4, RoundingMode.HALF_UP);

  private QueryResultFormatter()
  {
  }

  public static List<Map<String, Object>> forModel(List<Map<String, Object>> results)
  {
    List<Map<String, Object>> formatted = new ArrayList<>(results.size());

    for (Map<String, Object> row : results)
    {
      Map<String, Object> copy = new LinkedHashMap<>();

      row.forEach((key, value) -> copy.put(key, format(value)));

      formatted.add(copy);
    }

    return formatted;
  }

  static Object format(Object value)
  {
    BigDecimal decimal = toDecimal(value);

    if (decimal == null)
    {
      return value;
    }

    if (decimal.signum() == 0)
    {
      return 0L;
    }

    BigDecimal rounded = decimal.abs().compareTo(BigDecimal.ONE) >= 0 ? decimal.setScale(2, RoundingMode.HALF_UP) : decimal.round(SMALL_VALUE_PRECISION);
    BigDecimal stripped = rounded.stripTrailingZeros();

    if (stripped.scale() <= 0)
    {
      return stripped.toBigIntegerExact();
    }

    // Jackson writes BigDecimal with toString, which uses plain notation for
    // a positive scale down to 1E-6. Smaller values are not expected here.
    return stripped;
  }

  private static BigDecimal toDecimal(Object value)
  {
    if (value instanceof Double d)
    {
      return d.isNaN() || d.isInfinite() ? null : BigDecimal.valueOf(d);
    }

    if (value instanceof Float f)
    {
      return f.isNaN() || f.isInfinite() ? null : new BigDecimal(Float.toString(f));
    }

    if (value instanceof BigDecimal b)
    {
      return b;
    }

    return null;
  }
}
