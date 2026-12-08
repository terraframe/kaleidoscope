package net.geoprism.geoai.explorer.eval.check;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import net.geoprism.geoai.explorer.eval.check.NumberExtractor.Candidate;

public class NumberExtractorTest
{
  private static boolean found(String text, double expected)
  {
    return found(text, expected, 0.005);
  }

  private static boolean found(String text, double expected, double tolerance)
  {
    List<Candidate> candidates = NumberExtractor.extract(text);

    return NumberExtractor.contains(candidates, expected, tolerance);
  }

  @Test
  public void readsThousandsSeparatorsAndCurrency()
  {
    assertTrue(found("Combined impact **$3,971,732,216.82**", 3_971_732_216.82, 0));
    assertTrue(found("Day-time population < 65 years | 27,563", 27_563, 0));
  }

  @Test
  public void readsScaleWordsAfterUnicodeSpaces()
  {
    // gpt-oss writes a narrow no-break space (U+202F) before scale words.
    assertTrue(found("structure value **$442\u202Fmillion**", 442_364_313.25, 0));
    assertTrue(found("$71.6\u00A0million", 71_623_142.19, 0));
  }

  @Test
  public void readsScaleWords()
  {
    assertTrue(found("about $3.97 billion at risk", 3_971_732_216.82, 0));
    assertTrue(found("$264.3M", 264_251_308.32, 0));
    assertTrue(found("27.6 thousand people", 27_563, 0));
  }

  @Test
  public void roundingBeyondWhatIsShownFails()
  {
    assertFalse(found("about $3 billion at risk", 3_971_732_216.82, 0.005));
    assertFalse(found("27,600 people", 27_563, 0));
  }

  @Test
  public void toleranceAllowsSmallDifferences()
  {
    assertTrue(found("27,600 people", 27_563, 0.005));
    assertFalse(found("28,000 people", 27_563, 0.005));
  }

  @Test
  public void ignoresDigitsInsideIdentifiers()
  {
    assertFalse(found("obj:Structure-pop2pmu65", 65, 0));
    assertFalse(found("obj:Structure-pop2pmu65", 2, 0));
  }

  @Test
  public void readsNumbersInMarkdownTables()
  {
    String table = """
        | Scenario | Structures | Contents |
        | --- | --- | --- |
        | No mitigation | 2,436,235,025.35 | 1,535,497,191.47 |
        | Combo plan | 174,593,228.53 | 89,658,079.79 |
        """;

    assertTrue(found(table, 2_436_235_025.35, 0));
    assertTrue(found(table, 89_658_079.79, 0));
  }

  @Test
  public void zeroMatchesOnlyZero()
  {
    assertTrue(found("0 people", 0, 0.005));
    assertFalse(found("1 person", 0, 0.005));
  }

  @Test
  public void readsNegativeNumbers()
  {
    assertTrue(found("a change of -1,250", -1250, 0));
  }
}
