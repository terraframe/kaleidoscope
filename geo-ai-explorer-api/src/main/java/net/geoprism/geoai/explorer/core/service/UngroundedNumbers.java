/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.core.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Finds the numbers in an answer that do not come from anywhere. The model has
 * been seen answering a data question without running a query, with a table
 * of invented dollar figures. A number with no source is one it made up.
 *
 * A number has a source when it is in the conversation (the earlier messages
 * and the question) or the prompt, or when it is the sum, difference, product,
 * mean, ratio or percentage of two numbers of the conversation ("the combo plan
 * saves $428,373,843.15"). Prompt numbers count only as they are: they are
 * examples, and combining them would explain too much. Single digits of the
 * question count as sources too, as they are and combined ("across 3
 * scenarios", "if 2 people live in each"); those of the rest of the
 * conversation do not, as they are mostly labels ("option 1").
 *
 * Only use this on a turn that ran no tool: an answer computed from a tool's
 * output may hold numbers derived in ways this cannot follow.
 *
 * A number counts when it has two or more digits, a thousands separator or a
 * decimal point, so single digits ("2 scenarios", "option 1") are left alone,
 * as are years. Two digits count because the model has been seen inventing a
 * small count too ("84 structures" for 2,341). A single digit of money counts
 * ("$5M"). Code blocks, inline code and link targets are skipped: they hold
 * URIs, codes and SPARQL, not figures. A rounded restatement of a source
 * ("$442 million", "3.7 thousand") counts as that source, and so does a
 * source's scaled figure written out ("$15,300,000" for "$15.3M").
 *
 * A number that is part of a code is not a figure: one joined to a letter
 * ("Alternative 12B", "PLAN_EVAL_234", "Structure 2012X", "FY26"), joined to a
 * word by a hyphen ("FloodScenario-12", "I-35"), one of a dotted run
 * ("v2.1.3", "3.5.1"), or a version ("HEC-FDA version 2.0"). A scale or unit written against a number ("$15.3M",
 * "500K", "12ft") is split from it first, so that the number counts; a bare
 * integer followed by an uppercase B or M ("Alternative 12B", "Area 4M") is
 * a code unless it is money. Labels without letters attached ("Scenario 12")
 * count, and have a source when the conversation names them. NumberFormatsTest
 * lists how each way of writing a number is read.
 */
public final class UngroundedNumbers
{
  /**
   * A figure: "1,234,567.89", "3.29", "84", or a single digit of money ("$5").
   * Not part of a code: no letter, digit or dot directly before it, and no
   * word joined by a hyphen ("I-35"); no letter after it, nor a dot or comma
   * that continues it ("3.5.1"). A dot or comma that ends a sentence or a
   * list item ("is 84.", "84, 92") ends the figure.
   */
  private static final Pattern  NUMBER = Pattern.compile("(?<![\\w.]|[A-Za-z]-)\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?(?!\\w|[.,]\\d)" //
      + "|(?<![\\w.,]|[A-Za-z]-)\\d+\\.\\d+(?!\\w|[.,]\\d)" //
      + "|(?<![\\w.,]|[A-Za-z]-)\\d{2,}(?!\\w|[.,]\\d)" //
      + "|(?<=\\$)[1-9](?!\\w|[.,]\\d)");

  private static final Pattern  DIGIT  = Pattern.compile("(?<![\\w.,]|[A-Za-z]-)\\d(?!\\w|[.,]\\d)");

  /**
   * A scale or unit written against its number: "$15.3M", "500K", "$2bn",
   * "12ft", "10x". Group 1 is the dollar sign, if any, group 2 the number and
   * group 3 the suffix.
   */
  private static final Pattern  SUFFIX = Pattern.compile("(?<![\\w.])(\\$?)(\\d[\\d,]*(?:\\.\\d+)?)(K|k|M|m|MM|B|b|bn|BN|ft|mi|km|cm|mm|cfs|ac|sf|sqft|yrs?|hrs?|x)\\b");

  /**
   * A scaled figure: "15.3M", "$2 bn", "442 million". Group 1 is the number
   * and group 2 the scale.
   */
  private static final Pattern  SCALED = Pattern.compile("(?<![\\w.])(\\d[\\d,]*(?:\\.\\d+)?) ?(K|k|thousand|M|MM|million|B|bn|BN|billion)\\b");

  private static final Pattern  FENCED = Pattern.compile("```.*?```", Pattern.DOTALL);

  private static final Pattern  INLINE = Pattern.compile("`[^`\\n]*`");

  /** A version: "version 2.0", "ver. 6.4", "v2", "HEC-RAS 6.4.1". */
  private static final Pattern  VERSION = Pattern.compile("(?i)\\b(?:version|ver\\.?|v)\\s?\\d+(?:\\.\\d+)*|\\b\\d+\\.\\d+\\.\\d+(?:\\.\\d+)*\\b");

  private static final Pattern  LINK   = Pattern.compile("\\]\\([^)]*\\)|<[^>\\s]*>|\\b(?:https?|loc):\\S+");

  /** Rounded restatements: as is, in thousands, millions or billions. */
  private static final double[] SCALES = { 1, 1e3, 1e6, 1e9 };

  private UngroundedNumbers()
  {
  }

  /**
   * @param conversation
   *          the earlier messages and the question
   * @param reference
   *          other text the model was given, such as the prompt
   * @return the numbers of the answer, as written, that have no source; empty
   *         when every number has one
   */
  public static List<String> find(String answer, Collection<String> conversation, Collection<String> reference)
  {
    return find(answer, null, conversation, reference);
  }

  /**
   * @param question
   *          the user's message, whose single digits also count
   * @param history
   *          the earlier messages
   * @param reference
   *          other text the model was given, such as the prompt
   * @return the numbers of the answer, as written, that have no source; empty
   *         when every number has one
   */
  public static List<String> find(String answer, String question, Collection<String> history, Collection<String> reference)
  {
    List<String> candidates = numbers(prose(answer));

    if (candidates.isEmpty())
    {
      return List.of();
    }

    List<String> conversation = new ArrayList<>();
    conversation.add(question);
    conversation.addAll(history == null ? List.of() : history);

    double[] stated = concat(values(conversation), digits(question));
    stated = Arrays.stream(stated).distinct().toArray();
    double[] sources = concat(stated, values(reference), derive(stated), scaled(conversation), scaled(reference));

    Set<String> ungrounded = new LinkedHashSet<>();

    for (String candidate : candidates)
    {
      if (!isYear(candidate) && !hasSource(candidate, sources))
      {
        ungrounded.add(candidate);
      }
    }

    return List.copyOf(ungrounded);
  }

  /**
   * True when a source, rounded to the candidate's precision in units,
   * thousands, millions or billions, is the candidate.
   */
  static boolean hasSource(String candidate, double[] sources)
  {
    BigDecimal written = new BigDecimal(candidate.replace(",", ""));
    double value = written.doubleValue();
    double tolerance = Math.pow(10, -Math.max(written.scale(), 0)) / 2 + Math.abs(value) * 1e-12;

    for (double source : sources)
    {
      for (double scale : SCALES)
      {
        double scaled = source / scale;

        // Nobody writes "0.04 billion", and any source scales to near zero
        if (scale > 1 && Math.abs(scaled) < 1)
        {
          break;
        }

        if (Math.abs(scaled - value) <= tolerance)
        {
          return true;
        }
      }
    }

    return false;
  }

  /**
   * The sums, differences, products, means, ratios and percentages of every
   * pair.
   */
  private static double[] derive(double[] numbers)
  {
    List<Double> derived = new ArrayList<>();

    for (int i = 0; i < numbers.length; i++)
    {
      for (int j = i + 1; j < numbers.length; j++)
      {
        double a = numbers[i];
        double b = numbers[j];

        derived.add(a + b);
        derived.add(Math.abs(a - b));
        derived.add(a * b);
        derived.add((a + b) / 2);

        if (a != 0 && b != 0)
        {
          derived.add(a / b);
          derived.add(b / a);
          derived.add(a / b * 100);
          derived.add(b / a * 100);
          derived.add(Math.abs(a - b) / a * 100);
          derived.add(Math.abs(a - b) / b * 100);
        }
      }
    }

    return derived.stream().mapToDouble(Double::doubleValue).toArray();
  }

  private static double[] values(Collection<String> texts)
  {
    return texts.stream() //
        .filter(text -> text != null) //
        .flatMap(text -> numbers(text).stream()) //
        .mapToDouble(n -> Double.parseDouble(n.replace(",", ""))) //
        .distinct() //
        .toArray();
  }

  private static double[] digits(String question)
  {
    if (question == null)
    {
      return new double[0];
    }

    return DIGIT.matcher(splitSuffixes(prose(question))).results() //
        .mapToDouble(m -> Double.parseDouble(m.group())) //
        .distinct() //
        .toArray();
  }

  private static double[] concat(double[]... arrays)
  {
    return Arrays.stream(arrays).flatMapToDouble(Arrays::stream).toArray();
  }

  private static String prose(String answer)
  {
    if (answer == null)
    {
      return "";
    }

    String text = FENCED.matcher(answer).replaceAll(" ");
    text = INLINE.matcher(text).replaceAll(" ");

    text = LINK.matcher(text).replaceAll(" ");

    return VERSION.matcher(text).replaceAll(" ");
  }

  private static List<String> numbers(String text)
  {
    List<String> numbers = new ArrayList<>();
    Matcher matcher = NUMBER.matcher(splitSuffixes(text));

    while (matcher.find())
    {
      numbers.add(matcher.group());
    }

    return numbers;
  }

  /**
   * The figures of a text, as written, that are checked: those of its prose
   * once code, links and suffixes are set aside. Years are among them, though
   * never ungrounded.
   */
  static List<String> figures(String text)
  {
    return numbers(prose(text));
  }

  /**
   * The text with scales and units split from their numbers ("$15.3M" becomes
   * "$15.3 M"), so that the number is read. An integer followed by an
   * uppercase B or M is left joined ("Alternative 12B") unless it is money.
   */
  public static String splitSuffixes(String text)
  {
    if (text == null)
    {
      return null;
    }

    return SUFFIX.matcher(text).replaceAll(match -> {
      String number = match.group(2);
      String suffix = match.group(3);
      boolean money = !match.group(1).isEmpty();
      boolean plainInteger = number.chars().allMatch(Character::isDigit);
      boolean code = !money && plainInteger && ( suffix.equals("B") || suffix.equals("M") );

      return Matcher.quoteReplacement(code ? match.group() : match.group(1) + number + " " + suffix);
    });
  }

  /**
   * The scaled figures of the texts written out: 15,300,000 for "$15.3M".
   * They count as they are, like the reference.
   */
  private static double[] scaled(Collection<String> texts)
  {
    return texts.stream() //
        .filter(text -> text != null) //
        .flatMap(text -> SCALED.matcher(splitSuffixes(text)).results()) //
        .mapToDouble(m -> new BigDecimal(m.group(1).replace(",", "")).multiply(BigDecimal.valueOf(scale(m.group(2)))).doubleValue()) //
        .distinct() //
        .toArray();
  }

  private static double scale(String word)
  {
    return switch (word)
    {
      case "K", "k", "thousand" -> 1e3;
      case "M", "MM", "million" -> 1e6;
      default -> 1e9;
    };
  }

  private static boolean isYear(String number)
  {
    if (number.length() != 4 || !number.chars().allMatch(Character::isDigit))
    {
      return false;
    }

    int year = Integer.parseInt(number);

    return year >= 1800 && year <= 2100;
  }
}
