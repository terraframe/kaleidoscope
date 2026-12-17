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
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads section scenarios from
 * {@code llm-eval/report/sections/<category>/*.yaml} on the classpath. A
 * file's id is its path under {@code sections/} without the extension; an
 * {@code id} written in the file must agree with it.
 */
public final class SectionScenarioLoader
{
  /**
   * Strict: an unknown key is a typo, and fails instead of being ignored.
   */
  static final JsonMapper MAPPER = JsonMapper.builder() //
      .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES) //
      .enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY) //
      .build();

  private SectionScenarioLoader()
  {
  }

  /**
   * Every scenario, sorted by id.
   */
  public static List<SectionScenario> loadAll()
  {
    List<SectionScenario> scenarios = new ArrayList<>();

    resources(SectionSettings.SCENARIO_ROOT).forEach((id, resource) -> {
      try (InputStream stream = resource.getInputStream())
      {
        scenarios.add(parse(id, stream));
      }
      catch (IOException e)
      {
        throw new UncheckedIOException(e);
      }
    });

    scenarios.sort(Comparator.comparing(SectionScenario::id));

    return scenarios;
  }

  /**
   * Scenarios whose id matches any of the comma-separated globs in
   * {@code filter}, e.g. {@code capability/*,repro/ned-*}. A blank filter
   * matches everything.
   */
  public static List<SectionScenario> load(String filter)
  {
    List<SectionScenario> all = loadAll();

    if (filter == null || filter.isBlank())
    {
      return all;
    }

    List<PathMatcher> matchers = new ArrayList<>();

    for (String glob : filter.split(","))
    {
      matchers.add(FileSystems.getDefault().getPathMatcher("glob:" + glob.trim()));
    }

    return all.stream() //
        .filter(scenario -> matchers.stream().anyMatch(matcher -> matcher.matches(Path.of(scenario.id())))) //
        .toList();
  }

  public static SectionScenario parse(String id, InputStream yaml)
  {
    Map<String, Object> values = yamlMapping(id, yaml);

    Object declared = values.get("id");

    if (declared != null && !declared.equals(id))
    {
      throw new IllegalArgumentException("Section scenario file " + id + ".yaml declares id '" + declared + "'; the id must match the file path");
    }

    values.put("id", id);

    SectionScenario scenario;

    try
    {
      scenario = MAPPER.convertValue(values, SectionScenario.class);
    }
    catch (RuntimeException e)
    {
      throw new IllegalArgumentException("Section scenario " + id + " is invalid: " + e.getMessage(), e);
    }

    for (String required : new String[] { "template", "section", "facts" })
    {
      Object value = values.get(required);

      if (value == null || value.toString().isBlank())
      {
        throw new IllegalArgumentException("Section scenario " + id + " needs a " + required);
      }
    }

    if (scenario.use().isEmpty())
    {
      throw new IllegalArgumentException("Section scenario " + id + " uses no facts; a section is only written when facts are assigned to it");
    }

    return scenario;
  }

  /**
   * Every YAML file under a classpath folder, by its path under that folder
   * without the extension.
   */
  static Map<String, Resource> resources(String root)
  {
    try
    {
      Resource[] resources = new PathMatchingResourcePatternResolver().getResources("classpath*:" + root + "**/*.yaml");

      Map<String, Resource> byId = new LinkedHashMap<>();

      for (Resource resource : resources)
      {
        String url = resource.getURL().toString();
        int index = url.lastIndexOf(root);

        byId.put(url.substring(index + root.length(), url.length() - ".yaml".length()), resource);
      }

      return byId;
    }
    catch (IOException e)
    {
      throw new UncheckedIOException(e);
    }
  }

  static Map<String, Object> yamlMapping(String id, InputStream yaml)
  {
    Object document = new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml);

    if (!( document instanceof Map<?, ?> map ))
    {
      throw new IllegalArgumentException(id + " must be a YAML mapping");
    }

    Map<String, Object> values = new LinkedHashMap<>();
    map.forEach((key, value) -> values.put(String.valueOf(key), value));

    return values;
  }
}
