/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.eval.section;

import java.util.ArrayList;
import java.util.List;

import net.geoprism.geoai.explorer.core.model.ReportTemplate;
import net.geoprism.geoai.explorer.core.model.Section;
import net.geoprism.geoai.explorer.core.service.ReportTemplateService;
import net.geoprism.geoai.explorer.eval.section.FactFixtures.Fixture;
import net.geoprism.geoai.explorer.eval.section.FactFixtures.FixtureFact;

/**
 * What the section writer was given for one scenario: the template, the
 * section, and the facts. The scorer judges the section against it. Built
 * from files only, so a saved run can be re-scored without a database.
 */
public record SectionContext(ReportTemplate template, Section section, Fixture fixture, List<FixtureFact> facts)
{
  public static SectionContext of(SectionScenario scenario, ReportTemplateService templates, Fixture fixture)
  {
    ReportTemplate template = templates.get(scenario.template());

    if (template == null)
    {
      throw new IllegalArgumentException(scenario.id() + ": no report template " + scenario.template());
    }

    Section section = template.getSections().stream() //
        .filter(s -> s.getName().equals(scenario.section())) //
        .findFirst() //
        .orElseThrow(() -> new IllegalArgumentException(scenario.id() + ": template " + scenario.template() + " has no section '" + scenario.section() + "'"));

    if (fixture == null)
    {
      throw new IllegalArgumentException(scenario.id() + ": no fact fixture " + scenario.facts());
    }

    return new SectionContext(template, section, fixture, scenario.use().stream().map(key -> fact(fixture, key, scenario.id())).toList());
  }

  /**
   * Text the writer was given, other than the facts and notes, whose numbers
   * it may repeat as they are: the template's name and description, the
   * section's name and summary, the template's references and the project.
   * Not the section's example, which comes from another report.
   */
  public List<String> templateText()
  {
    List<String> text = new ArrayList<>();
    text.add(template.getName());
    text.add(template.getDescription());
    text.add(section.getName());
    text.add(section.getSummary());
    text.add(fixture.project());

    template.getReferences().forEach(reference -> {
      text.add(reference.getCitation());
      text.add(reference.getTitle());
      text.add(reference.getSummary());
      text.addAll(reference.getProvisions());
    });

    return text;
  }

  /**
   * The text of every fact the section was given: name, description and the
   * fact itself.
   */
  public List<String> factText()
  {
    List<String> text = new ArrayList<>();

    facts.forEach(fact -> {
      text.add(fact.name());
      text.add(fact.description());
      text.add(fact.text());
    });

    return text;
  }

  public static FixtureFact fact(Fixture fixture, String key, String where)
  {
    FixtureFact fact = fixture.facts().get(key);

    if (fact == null)
    {
      throw new IllegalArgumentException(where + ": fact fixture " + fixture.name() + " has no fact '" + key + "'");
    }

    return fact;
  }
}
