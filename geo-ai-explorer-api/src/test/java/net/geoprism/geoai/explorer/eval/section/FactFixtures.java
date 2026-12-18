/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.eval.section;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import net.geoprism.geoai.explorer.core.entity.Fact;
import net.geoprism.geoai.explorer.core.entity.Project;
import net.geoprism.geoai.explorer.core.service.FactService;
import net.geoprism.geoai.explorer.core.service.ProjectService;
import tools.jackson.databind.json.JsonMapper;

/**
 * The facts section scenarios write from, read from
 * {@code llm-eval/report/facts/<name>.yaml}. Each file is one project and its
 * facts, keyed by a name scenarios refer to them by:
 *
 * <pre>
 * project: Upper Guadalupe River
 * facts:
 *   population-at-risk:
 *     name: Population at risk by scenario
 *     description: People in structures at flood risk, day and night
 *     text: |
 *       ...the saved chat answer...
 * </pre>
 *
 * Fact ids are assigned when the facts are {@link #seed seeded} into the
 * database, which is where the section request's facts come from, and what
 * the section writer's get_fact tool reads.
 */
public final class FactFixtures
{
  /**
   * One fact as the fixture writes it: what a user would have saved from a
   * chat answer (or typed in).
   *
   * @param statements
   *          the SPARQL the answer was computed with, if any; stored as a
   *          JSON array, as the application stores a saved answer's, so the
   *          writer sees it through get_fact as it would a real fact's
   */
  public record FixtureFact(String name, String description, String text, List<String> statements)
  {
    public FixtureFact
    {
      statements = statements == null ? List.of() : List.copyOf(statements);
    }
  }

  /**
   * One fixture file.
   */
  public record Fixture(String name, String project, Map<String, FixtureFact> facts)
  {
    public Fixture
    {
      facts = facts == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(facts));
    }
  }

  /**
   * A fixture once it is in the database.
   *
   * @param facts
   *          the saved facts, by key, with their ids
   */
  public record Seeded(Fixture fixture, Long projectId, Map<String, Fact> facts)
  {
    public List<Long> ids(List<String> keys)
    {
      return keys.stream().map(key -> require(key).getId()).toList();
    }

    public List<Fact> facts(List<String> keys)
    {
      return keys.stream().map(this::require).toList();
    }

    private Fact require(String key)
    {
      Fact fact = facts.get(key);

      if (fact == null)
      {
        throw new IllegalArgumentException("Fact fixture " + fixture.name() + " has no fact '" + key + "'");
      }

      return fact;
    }
  }

  private FactFixtures()
  {
  }

  /**
   * Every fixture file, by name.
   */
  public static Map<String, Fixture> loadAll()
  {
    Map<String, Fixture> fixtures = new LinkedHashMap<>();

    SectionScenarioLoader.resources(SectionSettings.FACTS_ROOT).forEach((name, resource) -> {
      try (InputStream stream = resource.getInputStream())
      {
        fixtures.put(name, parse(name, stream));
      }
      catch (IOException e)
      {
        throw new UncheckedIOException(e);
      }
    });

    return fixtures;
  }

  public static Fixture parse(String name, InputStream yaml)
  {
    Map<String, Object> values = SectionScenarioLoader.yamlMapping("Fact fixture " + name, yaml);
    values.put("name", name);

    Fixture fixture;

    try
    {
      fixture = SectionScenarioLoader.MAPPER.convertValue(values, Fixture.class);
    }
    catch (RuntimeException e)
    {
      throw new IllegalArgumentException("Fact fixture " + name + " is invalid: " + e.getMessage(), e);
    }

    if (fixture.project() == null || fixture.project().isBlank())
    {
      throw new IllegalArgumentException("Fact fixture " + name + " needs a project");
    }

    fixture.facts().forEach((key, fact) -> {
      if (fact.name() == null || fact.name().isBlank() || fact.description() == null || fact.description().isBlank() || fact.text() == null || fact.text().isBlank())
      {
        throw new IllegalArgumentException("Fact " + key + " of fixture " + name + " needs a name, a description and a text");
      }
    });

    return fixture;
  }

  /**
   * Saves every fixture as a project with its facts. Projects are shared by
   * every run: the section writer only reads them.
   */
  public static Map<String, Seeded> seed(Map<String, Fixture> fixtures, ProjectService projects, FactService facts)
  {
    Map<String, Seeded> seeded = new LinkedHashMap<>();

    for (Fixture fixture : fixtures.values())
    {
      Project project = projects.save(Project.builder().name(fixture.project()).build());

      Map<String, Fact> saved = fixture.facts().entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> {
        FixtureFact fact = entry.getValue();

        return facts.save(Fact.builder() //
            .project(project) //
            .name(fact.name()) //
            .description(fact.description()) //
            .text(fact.text()) //
            .statements(JsonMapper.shared().writeValueAsString(fact.statements())) //
            .build());
      }, (a, b) -> a, LinkedHashMap::new));

      seeded.put(fixture.name(), new Seeded(fixture, project.getId(), saved));
    }

    return seeded;
  }
}
