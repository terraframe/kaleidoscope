/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.eval.section;

import net.geoprism.geoai.explorer.eval.EvalSettings;

/**
 * Settings of the report section writer's evaluation that differ from the
 * chat evaluation's. Everything else (model, cost limit, parallelism,
 * categories, tiers) is shared through {@link EvalSettings}.
 */
public final class SectionSettings
{
  /**
   * Classpath folder holding the section scenarios and fact fixtures.
   */
  public static final String REPORT_ROOT         = EvalSettings.RESOURCE_ROOT + "/report";

  public static final String SCENARIO_ROOT       = REPORT_ROOT + "/sections/";

  public static final String FACTS_ROOT          = REPORT_ROOT + "/facts/";

  /**
   * A section slower than this fails the latency check. Longer than a chat
   * turn: a section is a page of prose, and ReportService retries a failed
   * one.
   */
  public static final int    MAX_SECTION_SECONDS = 180;

  private SectionSettings()
  {
  }

  /**
   * The scenario filter: {@code -Deval.report.scenarios} when set, else the
   * tier's (see {@link EvalSettings#TIER_SCENARIOS}). Kept apart from
   * {@code -Deval.scenarios}, which selects chat scenarios, so that one run
   * can select both. Null selects every scenario.
   */
  public static String scenarioFilter()
  {
    String explicit = System.getProperty("eval.report.scenarios");

    if (explicit != null && !explicit.isBlank())
    {
      return explicit;
    }

    String filter = EvalSettings.TIER_SCENARIOS.get(EvalSettings.tier());

    return filter.isBlank() ? null : filter;
  }
}
