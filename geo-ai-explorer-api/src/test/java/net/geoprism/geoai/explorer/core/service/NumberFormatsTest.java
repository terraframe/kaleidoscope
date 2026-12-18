/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * The ways a number can be written in a chat answer or a report section, and
 * how the number checks ({@link UngroundedNumbers} for chat,
 * {@link SectionNumbers} for reports) read each one. Every row is a case; all
 * failing rows are reported together.
 *
 * To check a new way of writing a number, add a row. A row that expects
 * nothing means the text holds no figure to check: either it has none, or its
 * number is part of a code or label.
 */
public class NumberFormatsTest
{
  /** Text, and the figures read from it, as written. */
  private record Read(String text, String... figures)
  {
  }

  /** A figure written one way, from a source that wrote it another. */
  private record Grounding(String answer, String source, boolean grounded)
  {
  }

  private static Read read(String text, String... figures)
  {
    return new Read(text, figures);
  }

  private static Grounding grounded(String answer, String source)
  {
    return new Grounding(answer, source, true);
  }

  private static Grounding ungrounded(String answer, String source)
  {
    return new Grounding(answer, source, false);
  }

  /** How each way of writing a number is read, in chat and in reports alike. */
  private static final List<Read> READS = List.of( //
      // Plain figures
      read("There are 84 structures", "84"), //
      read("3,668 people", "3,668"), //
      read("$467,563,661.16 at risk", "467,563,661.16"), //
      read("a BCR of 3.29", "3.29"), //
      read("0.2% AEP", "0.2"), //
      read("12% of structures", "12"), //
      read("12.5 % of structures", "12.5"), //
      read("a loss of -12.5", "12.5"), //
      read("a loss of (1,234)", "1,234"), //
      read("+42 people", "42"), //
      read("~42 people", "42"), //
      read("#42 on the list", "42"), //
      read("No. 42", "42"), //
      read("12' of water", "12"), //
      read("12\" of rain", "12"), //
      read("**$39,189,818.01**", "39,189,818.01"), //
      read("| Residential | $213,929,873.63 |", "213,929,873.63"), //

      // Punctuation after a figure ends it
      read("The count is 84.", "84"), //
      read("The BCR is 3.29.", "3.29"), //
      read("The total is 3,668.", "3,668"), //
      read("between 84, 92 and 100", "84", "92", "100"), //
      read("84; 92: 100!", "84", "92", "100"), //
      read("(84)", "84"), //

      // Ranges and ratios
      read("10-20 people", "10", "20"), //
      read("10–20 people", "10", "20"), //
      read("1,000-2,000 structures", "1,000", "2,000"), //
      read("a 1/100 chance", "100"), //
      read("1 in 100", "100"), //
      read("a 3:1 ratio"), //
      read("the 100-year flood", "100"), //

      // Scales and units written against the number
      read("$15.3M in damages", "15.3"), //
      read("$15.3 million in damages", "15.3"), //
      read("$1.2B total", "1.2"), //
      read("$2bn total", "2"), //
      read("$12M at risk", "12"), //
      read("$5M at risk", "5"), //
      read("$5 million at risk", "5"), //
      read("about 500K people", "500"), //
      read("about 500k people", "500"), //
      read("1,200K people", "1,200"), //
      read("12ft deep", "12"), //
      read("3.5ft deep", "3.5"), //
      read("12 ft deep", "12"), //
      read("12m deep", "12"), //
      read("45 cfs", "45"), //
      read("45cfs", "45"), //
      read("10x more", "10"), //

      // Single digits are labels or small counts, unless they are money other than $0
      read("Scenario 2"), //
      read("across 3 scenarios"), //
      read("option 1."), //
      read("$5", "5"), //
      read("$0 in damages"), //

      // Codes and labels
      read("Scenario 12", "12"), //
      read("Study Area 12", "12"), //
      read("Alternative 12B"), //
      read("Alt 3B"), //
      read("Area 4M"), //
      read("PLAN_EVAL_234"), //
      read("Structure 2012X"), //
      read("FloodScenario-12"), //
      read("I-35 corridor"), //
      read("COVID-19"), //
      read("H2O"), //
      read("FY26"), //
      read("FY2026"), //
      read("v2.1.3"), //
      read("version 2.1.3"), //
      read("HEC-FDA version 2.0."), //
      read("HEC-RAS 6.4.1"), //
      read("ver. 6.4"), //
      read("v2 of the plan"), //
      read("2nd and 21st"), //
      read("42nd Street"), //
      read("1e6"), //
      read("abc123def"), //

      // Years are read, but never ungrounded (see YEARS)
      read("in 2025", "2025"), //
      read("Q3 2025", "2025"), //

      // Code, inline code and links
      read("`Structure-pop2pmu65` and `LIMIT 1000`"), //
      read("```sparql\nSELECT * WHERE { ?s ?p ?o } LIMIT 1000\n```"), //
      read("[84 structures](https://spn.geoprism.net#ProjectArea-12)", "84"), //
      read("<https://spn.geoprism.net/1234>"), //
      read("loc:1234"), //
      read("https://example.com/report/2024/42") //
  );

  /** A figure in the answer and the same figure written another way. */
  private static final List<Grounding> GROUNDINGS = List.of( //
      grounded("84 structures", "84"), //
      grounded("3,668 people", "3668"), //
      grounded("3668 people", "3,668"), //
      grounded("The total is 3,668.", "dayTotal: 3668"), //

      // Rounding and scales, both ways
      grounded("$442 million", "442364313.25"), //
      grounded("$442.4M", "442364313.25"), //
      grounded("3.7 thousand people", "3668"), //
      grounded("3.7K people", "3668"), //
      grounded("$15.3M", "$15.3M"), //
      grounded("$15.3 million", "$15.3M"), //
      grounded("$15.3M", "15,300,000"), //
      grounded("$15,300,000", "$15.3M"), //
      grounded("$15,300,000", "$15.3 million"), //
      grounded("$15M", "15,300,000"), //
      grounded("$5M", "$5.2M"), //
      ungrounded("$443 million", "442364313.25"), //
      ungrounded("$15.4M", "15,300,000"), //
      ungrounded("$6M", "$5.2M"), //
      ungrounded("$15,312,000", "$15.3M"), //

      // Labels have a source when the conversation names them
      grounded("Scenario 12", "Scenario 12"), //
      ungrounded("Scenario 12", "Scenario 1"), //
      grounded("Alternative 12B costs 45", "Alternative 12B costs 45"), //

      // Codes are never figures, so need no source
      grounded("FloodScenario-12 and I-35", ""), //
      grounded("PLAN_EVAL_234", ""), //

      // Invented
      ungrounded("84 structures", "2,341 structures"), //
      ungrounded("The BCR is 3.29.", "a BCR of 3.30") //
  );

  private static final List<String> YEARS = List.of("1800", "1999", "2025", "2100");

  @Test
  public void readsEachWayOfWritingANumber()
  {
    assertAll(READS.stream().map(row -> (Executable) () -> //
    assertEquals(Arrays.asList(row.figures()), UngroundedNumbers.figures(row.text()), "reading: " + row.text())));
  }

  /** Chat answers and report sections read numbers the same way. */
  @Test
  public void reportsReadNumbersAsChatDoes()
  {
    assertAll(READS.stream().filter(row -> !row.text().contains("```")).map(row -> (Executable) () -> //
    assertEquals(Arrays.asList(row.figures()), UngroundedNumbers.figures(SectionNumbers.prose(row.text())), "reading in a report: " + row.text())));
  }

  @Test
  public void groundsEachWayOfRestatingAFigure()
  {
    assertAll(GROUNDINGS.stream().map(row -> (Executable) () -> {
      List<String> ungrounded = UngroundedNumbers.find(row.answer(), List.of(row.source()), List.of());

      assertEquals(row.grounded(), ungrounded.isEmpty(), "answer \"" + row.answer() + "\" from source \"" + row.source() + "\", ungrounded: " + ungrounded);
    }));
  }

  /** The same restatements, as a report section from a fact. */
  @Test
  public void groundsReportFiguresAsChatDoes()
  {
    assertAll(GROUNDINGS.stream().map(row -> (Executable) () -> {
      List<String> ungrounded = SectionNumbers.ungrounded(row.answer(), List.of(row.source()), null, List.of());

      assertEquals(row.grounded(), ungrounded.isEmpty(), "section \"" + row.answer() + "\" from fact \"" + row.source() + "\", ungrounded: " + ungrounded);
    }));
  }

  @Test
  public void yearsNeedNoSource()
  {
    assertAll(Stream.concat(YEARS.stream(), Stream.of("1799", "2101")).map(year -> (Executable) () -> {
      boolean isYear = YEARS.contains(year);

      assertEquals(isYear, UngroundedNumbers.find("In " + year + " the flood came.", List.of(), List.of()).isEmpty(), year);
    }));
  }

  /** What a report also sets aside: numbering, thresholds and illustrations. */
  @Test
  public void reportsAlsoSetAsideNumberingAndThresholds()
  {
    List<Read> reportOnly = List.of( //
        read("Table 21 shows", ""), //
        read("see Figure 3.2", ""), //
        read("Appendix B-4", ""), //
        read("Section 7.1", ""), //
        read("Fact 12 states", ""), //
        read("## 3.5.1 National Economic Development", ""), //
        read("### **2.3** Results", ""), //
        read("#42 is not a heading", "42"), //
        read("BCRs above 3.0", ""), //
        read("below 1.0", ""), //
        read("more than 90% of people", ""), //
        read("more than 2,563 people", "2,563"), //
        read("at least $15.3M", "15.3") //
    );

    assertAll(reportOnly.stream().map(row -> (Executable) () -> //
    assertEquals(Arrays.stream(row.figures()).filter(f -> !f.isEmpty()).toList(), UngroundedNumbers.figures(SectionNumbers.prose(row.text())), "reading in a report: " + row.text())));

    assertEquals("Discount rate – not provided", SectionNumbers.stripIllustrations("Discount rate (e.g., 2.5 %) – not provided"));
  }
}
