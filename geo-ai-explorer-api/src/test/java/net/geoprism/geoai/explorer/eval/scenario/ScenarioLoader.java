package net.geoprism.geoai.explorer.eval.scenario;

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

import net.geoprism.geoai.explorer.eval.EvalSettings;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads scenario files from {@code llm-eval/scenarios/<category>/*.yaml} on
 * the classpath. A file's id is its path under {@code scenarios/} without the
 * extension; an {@code id} written in the file must agree with it.
 */
public final class ScenarioLoader
{
  public static final String      SCENARIO_ROOT = EvalSettings.RESOURCE_ROOT + "/scenarios/";

  private static final JsonMapper MAPPER        = JsonMapper.builder() //
      .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES) //
      .enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY) //
      .build();

  private ScenarioLoader()
  {
  }

  /**
   * Every scenario, sorted by id.
   */
  public static List<Scenario> loadAll()
  {
    try
    {
      PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
      Resource[] resources = resolver.getResources("classpath*:" + SCENARIO_ROOT + "**/*.yaml");

      List<Scenario> scenarios = new ArrayList<>();

      for (Resource resource : resources)
      {
        String url = resource.getURL().toString();
        int index = url.lastIndexOf(SCENARIO_ROOT);
        String id = url.substring(index + SCENARIO_ROOT.length(), url.length() - ".yaml".length());

        try (InputStream stream = resource.getInputStream())
        {
          scenarios.add(parse(id, stream));
        }
      }

      scenarios.sort(Comparator.comparing(Scenario::id));

      return scenarios;
    }
    catch (IOException e)
    {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * Scenarios whose id matches any of the comma-separated globs in
   * {@code filter}, e.g. {@code demo/*,repro/justin-*}. A blank filter
   * matches everything.
   */
  public static List<Scenario> load(String filter)
  {
    List<Scenario> all = loadAll();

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

  public static Scenario parse(String id, InputStream yaml)
  {
    Object document = new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml);

    if (!(document instanceof Map<?, ?> map))
    {
      throw new IllegalArgumentException("Scenario " + id + " must be a YAML mapping");
    }

    Map<String, Object> values = new LinkedHashMap<>();
    map.forEach((key, value) -> values.put(String.valueOf(key), value));

    Object declared = values.get("id");

    if (declared != null && !declared.equals(id))
    {
      throw new IllegalArgumentException("Scenario file " + id + ".yaml declares id '" + declared + "'; the id must match the file path");
    }

    values.put("id", id);

    Scenario scenario;

    try
    {
      scenario = MAPPER.convertValue(values, Scenario.class);
    }
    catch (RuntimeException e)
    {
      throw new IllegalArgumentException("Scenario " + id + " is invalid: " + e.getMessage(), e);
    }

    if (scenario.turns().isEmpty())
    {
      throw new IllegalArgumentException("Scenario " + id + " has no turns");
    }

    for (int i = 0; i < scenario.turns().size(); i++)
    {
      Scenario.Turn turn = scenario.turns().get(i);

      if (turn.user() == null || turn.user().isBlank())
      {
        throw new IllegalArgumentException("Scenario " + id + " turn " + ( i + 1 ) + " has no user text");
      }

      if (turn.pinned() && turn.expect() != Scenario.Expectation.NONE)
      {
        throw new IllegalArgumentException("Scenario " + id + " turn " + ( i + 1 ) + " has a pinned assistant reply and checks; a pinned turn is not sent to the model, so it can't be checked");
      }
    }

    if (scenario.turns().get(scenario.turns().size() - 1).pinned())
    {
      throw new IllegalArgumentException("Scenario " + id + " ends with a pinned turn; the last turn must be sent to the model");
    }

    return scenario;
  }
}
