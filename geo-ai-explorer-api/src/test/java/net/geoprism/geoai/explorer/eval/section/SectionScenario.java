/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.eval.section;

import java.util.List;

import net.geoprism.geoai.explorer.eval.EvalSettings;

/**
 * One request to the report section writer, and what the section it writes
 * must satisfy. Loaded from
 * {@code llm-eval/report/sections/<category>/<name>.yaml}.
 *
 * @param id
 *          {@code <category>/<name>}, matching the file path
 * @param template
 *          the report template's id, as {@code ReportTemplateService} knows it
 * @param section
 *          the section's name, exactly as the template gives it
 * @param facts
 *          the fact fixture file, {@code llm-eval/report/facts/<facts>.yaml}
 * @param use
 *          the keys of the fixture's facts assigned to the section, in order
 * @param notes
 *          the user's own guidance for the section, or null
 * @param passRate
 *          overrides the category's threshold when set
 * @param repetitions
 *          overrides {@link EvalSettings#repetitionsFor} when set
 */
public record SectionScenario(String id, String description, List<String> tags, Double passRate, Integer repetitions, String template, String section, String facts, List<String> use, String notes, Expectation expect)
{
  public SectionScenario
  {
    tags = tags == null ? List.of() : List.copyOf(tags);
    use = use == null ? List.of() : List.copyOf(use);
    expect = expect == null ? Expectation.NONE : expect;
  }

  /**
   * Checks on the section beyond the ones every section gets (see
   * {@link SectionScorer}).
   *
   * @param factsUsed
   *          facts at least one of whose figures must appear in the section.
   *          Left out: every fact in {@code use} that has figures. Empty: none.
   * @param values
   *          numbers the section must state, such as a net benefit the
   *          writer has to work out from the facts; a value matches within
   *          the rounding the section shows
   * @param mentions
   *          text that must all appear (case and spacing ignored)
   * @param mentionsAny
   *          text of which at least one must appear, e.g. the ways a writer
   *          may say that the facts don't cover something
   * @param notMentions
   *          text that must not appear, e.g. a place only the template's
   *          example talks about
   * @param toolCalled
   *          tools that must be called
   * @param toolNotCalled
   *          tools that must not be called
   * @param judge
   *          a rubric for the judge model, when one is configured
   * @param maxSeconds
   *          overrides {@link SectionSettings#MAX_SECTION_SECONDS}
   */
  public record Expectation(List<String> factsUsed, List<Double> values, List<String> mentions, List<String> mentionsAny, List<String> notMentions, List<String> toolCalled, List<String> toolNotCalled, String judge, Integer maxSeconds)
  {
    public static final Expectation NONE = new Expectation(null, null, null, null, null, null, null, null, null);

    public Expectation
    {
      // factsUsed stays null when left out: it then means every fact in use
      factsUsed = factsUsed == null ? null : List.copyOf(factsUsed);
      values = values == null ? List.of() : List.copyOf(values);
      mentions = mentions == null ? List.of() : List.copyOf(mentions);
      mentionsAny = mentionsAny == null ? List.of() : List.copyOf(mentionsAny);
      notMentions = notMentions == null ? List.of() : List.copyOf(notMentions);
      toolCalled = toolCalled == null ? List.of() : List.copyOf(toolCalled);
      toolNotCalled = toolNotCalled == null ? List.of() : List.copyOf(toolNotCalled);
    }
  }

  /**
   * The scenario's top-level folder, which sets its threshold and
   * repetitions as for the chat scenarios (see {@link EvalSettings}).
   */
  public String category()
  {
    int slash = id.indexOf('/');

    return slash > 0 ? id.substring(0, slash) : "";
  }

  public double threshold()
  {
    return passRate != null ? passRate : EvalSettings.passRateFor(category());
  }

  public int repetitionCount()
  {
    return repetitions != null ? repetitions : EvalSettings.repetitionsFor(category());
  }

  /**
   * Report-only scenarios (threshold 0) never fail the build.
   */
  public boolean reportOnly()
  {
    return threshold() <= 0;
  }

  /**
   * The request as a line of the run transcript, in place of a user message.
   */
  public String describeRequest()
  {
    return "Write '" + section + "' of " + template + " from " + facts + " facts " + use + ( notes == null || notes.isBlank() ? "" : ", notes: " + notes );
  }
}
