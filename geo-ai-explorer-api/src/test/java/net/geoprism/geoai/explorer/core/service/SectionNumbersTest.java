/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

public class SectionNumbersTest
{
  private static final String FACT = """
      Value at risk by occupancy, no mitigation:

      | Occupancy | Total |
      | --- | --- |
      | Residential | $320,894,810.38 |
      | Commercial | $88,708,819.61 |
      | Public | $31,635,334.60 |
      | Industrial | $26,324,696.58 |

      Average annual costs of the Combination Plan: $6.8M; benefits: $22.4M.
      """;

  @Test
  public void figuresFromTheFactsAreGrounded()
  {
    String section = """
        ### 3.5.1 National Economic Development

        Table 21 and Fact 12 show the Combination Plan's net annual benefit of $15.6M
        (BCR 3.29, above 3.0), on $467.6 million at risk in total; residential is $320,894,810.38.
        """;

    assertEquals(List.of(), SectionNumbers.ungrounded(section, List.of(FACT), null, List.of()));
  }

  @Test
  public void aWrongTotalAndAnInventedFigureAreNot()
  {
    String section = "The total at risk is $467,563,641.27, and the plan costs $14.0M a year.";

    assertEquals(List.of("467,563,641.27", "14.0"), SectionNumbers.ungrounded(section, List.of(FACT), null, List.of()));
  }

  @Test
  public void notesAndTheTemplateAreSources()
  {
    String section = "The sponsor's 2,400 households, under 33 CFR Part 234.";

    assertEquals(List.of(), SectionNumbers.ungrounded(section, List.of(FACT), "About 2,400 households.", List.of("33 CFR Part 234")));
    assertEquals(List.of("2,400"), SectionNumbers.ungrounded(section, List.of(FACT), null, List.of("33 CFR Part 234")));
  }

@Test
  public void columnTotalsAddUpEachTableColumn()
  {
    String fact = """
        Value at risk by occupancy:

        | Occupancy | Total |
        | --- | --- |
        | Residential | $320,894,810.38 |
        | Commercial | $88,708,819.61 |
        | Public | **$31,635,334.60** |
        | Industrial | $26,324,696.58 |

        | Plan | Net |
        | --- | --- |
        | 4 | -$2.0M |
        | 7 | $13.3M |
        """;

    // Two figures are a pairwise sum already; only longer columns get a total
    assertEquals("467563661.17", SectionNumbers.columnTotals(fact));
  }

  @Test
  public void roundThresholdsAreNotFigures()
  {
    String prose = SectionNumbers.prose("Both have BCRs above 3.0, the other below 1.0; more than 90% fewer people, over 2,563 people.");

    assertFalse(prose.contains("3.0"), prose);
    assertFalse(prose.contains("1.0"), prose);
    assertFalse(prose.contains("90"), prose);
    assertTrue(prose.contains("2,563"), "a precise bound is still a figure: " + prose);
  }

  @Test
  public void illustrationsWithFiguresAreStripped()
  {
    assertEquals("- **Discount rate** – not provided.", SectionNumbers.stripIllustrations("- **Discount rate** (e.g., 2.5 %) – not provided."));
    assertEquals("The period of analysis is not stated.", SectionNumbers.stripIllustrations("The period of analysis (for example, a 50-year horizon) is not stated."));
    assertEquals("A tool (e.g., HEC-FDA) was not named.", SectionNumbers.stripIllustrations("A tool (e.g., HEC-FDA) was not named."), "no figure, so kept");
    assertEquals("Day PAR (2,563) fell to 257.", SectionNumbers.stripIllustrations("Day PAR (2,563) fell to 257."), "not an illustration, so kept");
  }
}
