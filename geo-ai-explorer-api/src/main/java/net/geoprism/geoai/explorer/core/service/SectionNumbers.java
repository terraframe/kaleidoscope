/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.geoprism.geoai.explorer.core.model.ReportTemplate;
import net.geoprism.geoai.explorer.core.model.Section;

/**
 * Finds the figures of a report section that come from none of the facts it
 * was written from: the writer made them up, copied them from the template's
 * example (which describes another project), or got a sum wrong. See
 * {@link UngroundedNumbers}, which this applies to a section.
 *
 * A figure has a source when a fact or the user's notes state it, when it is
 * worked out from two of their figures (sum, difference, ratio, percentage...),
 * when it is the total of a column of a fact's table, or when the template's
 * text other than its example states it ("33 CFR"). Numbering that isn't data
 * ("Table 21", "Fact 12", a heading's "3.5.1") and round thresholds in a
 * comparison ("BCRs above 3.0") are not figures.
 *
 * The LLM evaluation suite checks sections with the same rules, so that what
 * it fails is what production rejects.
 */
public final class SectionNumbers
{
  /**
   * Numbering that is not data: "Table 21", "Figure 3.2", "Appendix B-4",
   * "Section 7.1", "Fact 12", and the numbering of a heading ("## 2.3
   * Results"). Writers copy the template example's table numbers, which is
   * harmless.
   */
  private static final Pattern NUMBERING    = Pattern.compile("(?i)\\b(?:table|figure|fig\\.|appendix|section|exhibit|chapter|paragraph|para\\.|fact)\\s+[A-Z]?-?\\d+(?:[.-]\\d+)*|(?m)^(#{1,6}[ \\t]*\\**[ \\t]*)[\\d.]+[ \\t]+");

  /**
   * Flood risk terms that hold numbers no fact states: the 1% and 0.2% annual
   * exceedance events are also the 100-year and 500-year floods, and a
   * benefit-cost ratio of 1.0 is where benefits just cover costs.
   */
  public static final String   DOMAIN_TERMS = "100-year 500-year 1.0";

  /**
   * A round threshold in a comparison: "BCRs above 3.0", "below 1.0", "more
   * than 90%". It bounds the figures rather than states one, so it isn't
   * checked against the facts. Only numbers with one significant digit count:
   * "more than 2,563" is still a figure.
   */
  private static final Pattern THRESHOLD    = Pattern.compile("(?i)\\b(above|over|exceed(?:s|ed|ing)?|more than|greater than|at least|below|under|less than|fewer than)(\\s+\\$?)(?:[1-9]0*(?:,000)*(?:\\.0+)?|0\\.[1-9])(?![\\d.,]*\\d)");

  /** A figure in a markdown table cell: "$1,234.56", "-2.0", "57". */
  private static final Pattern CELL_NUMBER  = Pattern.compile("^-?\\$?-?(\\d[\\d,]*(?:\\.\\d+)?)$");

  /**
   * A scale written against its number ("$15.3M", "$2bn"). UngroundedNumbers
   * only sees a number with no letter after it, so these are split ("15.3 M")
   * on every side before checking: reports write money this way.
   */
  private static final Pattern SCALE_SUFFIX = Pattern.compile("(\\d)(?=(?:[KkMmBb]|bn|BN)\\b)");

  /**
   * An illustration of a value in parentheses: "(e.g., 2.5 %)", "(for
   * example, a 50-year horizon)". Writers give one when naming a figure the
   * facts don't have, and take its value from the template's example.
   */
  private static final Pattern ILLUSTRATION = Pattern.compile("(?i)[ \\t]*\\((?:e\\.\\s?g\\.?|eg\\.|for example|for instance|such as)[,:]?\\s[^()\\n]*\\d[^()\\n]*\\)");

  private SectionNumbers()
  {
  }

  /**
   * The section without parenthesized illustrations that hold a figure:
   * "Discount rate (e.g., 2.5 %) – not provided" becomes "Discount rate – not
   * provided". Writers illustrate a missing figure with the template example's
   * value, however they are told not to, and a reader could take it for this
   * project's.
   */
  public static String stripIllustrations(String section)
  {
    return section == null ? null : ILLUSTRATION.matcher(section).replaceAll("");
  }

  /**
   * @param section
   *          the section the writer wrote
   * @param facts
   *          the text of the facts it was given
   * @param notes
   *          the user's notes for the section, or null
   * @param reference
   *          other text it was given that may state figures as they are: the
   *          template's text other than the example (see
   *          {@link #templateText}), the request's ids
   * @return the figures of the section, as written, that have no source
   */
  public static List<String> ungrounded(String section, Collection<String> facts, String notes, Collection<String> reference)
  {
    List<String> sources = new ArrayList<>();
    facts.forEach(text -> sources.add(splitScale(text)));
    sources.add(splitScale(notes));

    return UngroundedNumbers.find(prose(section), sources, reference(facts, reference));
  }

  /**
   * The text sources that count only as they are: the given reference, the
   * domain terms and the totals of the facts' table columns.
   */
  public static List<String> reference(Collection<String> facts, Collection<String> reference)
  {
    List<String> text = new ArrayList<>();
    reference.forEach(r -> text.add(splitScale(r)));
    text.add(DOMAIN_TERMS);
    facts.forEach(f -> text.add(columnTotals(f)));

    return text;
  }

  /**
   * The template's text the writer is given, except for the section examples:
   * they describe another project, so their figures are no source.
   */
  public static List<String> templateText(ReportTemplate template, Section section)
  {
    List<String> text = new ArrayList<>();

    if (template != null)
    {
      text.add(template.getName());
      text.add(template.getDescription());
      text.addAll(template.getNotes());

      template.getReferences().forEach(reference -> {
        text.add(reference.getCitation());
        text.add(reference.getTitle());
        text.add(reference.getSummary());
        text.addAll(reference.getProvisions());
        text.addAll(reference.getNotes());
      });
    }

    if (section != null)
    {
      text.add(section.getName());
      text.add(section.getSummary());
    }

    return text;
  }

  /**
   * The section with numbering that isn't data, round thresholds and code
   * removed, and scales split from their numbers.
   */
  public static String prose(String content)
  {
    if (content == null)
    {
      return "";
    }

    String text = NUMBERING.matcher(content.replaceAll("(?s)```.*?```", " ")).replaceAll("$1");

    return splitScale(THRESHOLD.matcher(text).replaceAll("$1$2"));
  }

  /**
   * The total of each column of figures in the markdown tables of a fact
   * ("Residential | $213,929,873.63", "Commercial | $48,228,938.15", ...), as
   * one line of figures. A section that totals a fact's table states a figure
   * no fact does, and that more than two of the fact's figures explain.
   */
  public static String columnTotals(String text)
  {
    List<String> totals = new ArrayList<>();
    List<List<String>> rows = new ArrayList<>();

    for (String line : ( ( text == null ? "" : text ) + "\n" ).split("\\R", -1))
    {
      String trimmed = line.trim();

      if (trimmed.startsWith("|"))
      {
        List<String> cells = new ArrayList<>();

        for (String cell : trimmed.replaceAll("^\\||\\|$", "").split("\\|", -1))
        {
          cells.add(cell.trim().replace("*", ""));
        }

        rows.add(cells);
      }
      else if (!rows.isEmpty())
      {
        int columns = rows.stream().mapToInt(List::size).max().orElse(0);

        for (int column = 0; column < columns; column++)
        {
          BigDecimal total = BigDecimal.ZERO;
          int figures = 0;

          for (List<String> row : rows)
          {
            Matcher matcher = column < row.size() ? CELL_NUMBER.matcher(row.get(column)) : null;

            if (matcher != null && matcher.matches())
            {
              BigDecimal figure = new BigDecimal(matcher.group(1).replace(",", ""));
              total = total.add(row.get(column).contains("-") ? figure.negate() : figure);
              figures++;
            }
          }

          if (figures > 2)
          {
            totals.add(total.toPlainString());
          }
        }

        rows.clear();
      }
    }

    return String.join(" ", totals);
  }

  public static String splitScale(String text)
  {
    return text == null ? null : SCALE_SUFFIX.matcher(text).replaceAll("$1 ");
  }
}
