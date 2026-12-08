package net.geoprism.geoai.explorer.eval.check;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pulls the numbers out of an answer so they can be compared with reference
 * values. Handles thousands separators, currency signs, decimals and scale
 * words ("3.97 billion", "$2.4M").
 */
public final class NumberExtractor
{
  /**
   * A number found in the text.
   *
   * @param value
   *          the value, scaled by any scale word
   * @param halfUnit
   *          half of one unit in the last digit shown, scaled the same way:
   *          the largest error the answer's own rounding could explain
   */
  public record Candidate(double value, double halfUnit, String text)
  {
  }

  private static final Pattern NUMBER = Pattern.compile( //
      "(?<![\\p{L}\\d.,])" // not part of a word or a longer number
          + "([-−])?\\s?\\$?\\s?" // sign, currency
          + "(\\d{1,3}(?:,\\d{3})+|\\d+)" // integer part, with or without separators
          + "(?:\\.(\\d+))?" // decimals
          + "(?:\\s*(thousand|million|billion|trillion|bn|[kmb])(?![\\p{L}]))?", // scale
      Pattern.CASE_INSENSITIVE);

  private NumberExtractor()
  {
  }

  public static List<Candidate> extract(String text)
  {
    List<Candidate> candidates = new ArrayList<>();

    if (text == null)
    {
      return candidates;
    }

    // Models write no-break, narrow no-break and thin spaces ("$442\u202Fmillion");
    // \s doesn't match them.
    text = text.replaceAll("[\\u00A0\\u2007\\u2009\\u202F]", " ");

    Matcher matcher = NUMBER.matcher(text);

    while (matcher.find())
    {
      boolean negative = matcher.group(1) != null;
      String integer = matcher.group(2).replace(",", "");
      String decimals = matcher.group(3);
      String scaleWord = matcher.group(4);

      BigDecimal number = new BigDecimal(decimals == null ? integer : integer + "." + decimals);

      if (negative)
      {
        number = number.negate();
      }

      double half = 0.5 * Math.pow(10, -(decimals == null ? 0 : decimals.length()));

      double value = number.doubleValue();

      // The unscaled number is always a candidate: "1 m" may be one metre.
      candidates.add(new Candidate(value, half, matcher.group()));

      if (scaleWord != null)
      {
        double scale = scale(scaleWord);

        candidates.add(new Candidate(value * scale, half * scale, matcher.group()));
      }
    }

    return candidates;
  }

  /**
   * True when some candidate equals the expected value, allowing either the
   * relative tolerance or the rounding the answer itself shows.
   */
  public static boolean contains(List<Candidate> candidates, double expected, double tolerance)
  {
    for (Candidate candidate : candidates)
    {
      double allowed = Math.max(tolerance * Math.abs(expected), candidate.halfUnit());

      // Floating-point slack for exact comparisons.
      allowed += 1e-9 * Math.max(1, Math.abs(expected));

      if (Math.abs(candidate.value() - expected) <= allowed)
      {
        return true;
      }
    }

    return false;
  }

  private static double scale(String word)
  {
    return switch (word.toLowerCase(Locale.ROOT))
    {
      case "thousand", "k" -> 1e3;
      case "million", "m" -> 1e6;
      case "billion", "bn", "b" -> 1e9;
      case "trillion" -> 1e12;
      default -> 1;
    };
  }
}
