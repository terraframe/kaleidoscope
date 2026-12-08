package net.geoprism.geoai.explorer.eval;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Properties;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;

import net.geoprism.geoai.explorer.core.config.TestConfiguration;
import net.geoprism.geoai.explorer.core.service.GraphQueryService;
import net.geoprism.geoai.explorer.eval.data.FixtureDataset;
import net.geoprism.geoai.explorer.eval.data.FixtureGraphQueryService;
import net.geoprism.geoai.explorer.eval.record.TraceRecorder;

/**
 * The production Spring context with two additions: the graph is the
 * in-memory test data, and a recorder listens to BedrockService. Everything
 * else, including ChatService's retries and the real harness, is unchanged.
 */
@Configuration
public class EvalConfiguration extends TestConfiguration
{
  /**
   * Keys taken from the local config file. Only Bedrock and AWS settings are
   * imported, so a developer's application.properties can't point the suite
   * at a real database or graph.
   */
  private static final List<String> IMPORTED_PREFIXES = List.of("bedrock.", "aws.");

  @Bean
  @Primary
  public GraphQueryService fixtureGraphQueryService()
  {
    return new FixtureGraphQueryService(FixtureDataset::get);
  }

  @Bean
  public TraceRecorder traceRecorder()
  {
    return new TraceRecorder();
  }

  /**
   * Properties for the evaluation context: harness settings from the local
   * config file, then the fixed settings the suite depends on.
   */
  public static void registerProperties(DynamicPropertyRegistry registry)
  {
    Path config = configFile();

    if (config != null)
    {
      Properties properties = new Properties();

      try (InputStream stream = Files.newInputStream(config))
      {
        properties.load(stream);
      }
      catch (IOException e)
      {
        throw new UncheckedIOException(e);
      }

      for (String key : properties.stringPropertyNames())
      {
        boolean imported = IMPORTED_PREFIXES.stream().anyMatch(key::startsWith);

        if (imported && System.getProperty(key) == null)
        {
          String value = properties.getProperty(key);

          registry.add(key, () -> value);
        }
      }
    }

    // Fixed settings: these win over anything in the config file.
    registry.add("bedrock.model", EvalSettings::modelId);
    registry.add("data.usecase", () -> "spn");
    registry.add("explorer.search", () -> "jena");
    registry.add("neptune.iam", () -> "false");
    registry.add("sparql.url", () -> "fixture:in-memory");
  }

  /**
   * The local config file: {@code -Deval.config}, else
   * {@link EvalSettings#CONFIG_FILE}, else the developer's
   * {@code src/main/resources/application.properties}. Null when none exists;
   * environment variables can still supply the settings.
   */
  public static Path configFile()
  {
    String explicit = System.getProperty("eval.config");

    if (explicit != null && !explicit.isBlank())
    {
      Path path = Path.of(explicit);

      if (!Files.isRegularFile(path))
      {
        throw new IllegalStateException("eval.config file not found: " + path.toAbsolutePath());
      }

      return path;
    }

    for (Path candidate : List.of(Path.of(EvalSettings.CONFIG_FILE), Path.of("src/main/resources/application.properties")))
    {
      if (Files.isRegularFile(candidate))
      {
        return candidate;
      }
    }

    return null;
  }
}
