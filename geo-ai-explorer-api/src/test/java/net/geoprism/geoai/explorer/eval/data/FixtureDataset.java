package net.geoprism.geoai.explorer.eval.data;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;

import org.apache.jena.geosparql.configuration.GeoSPARQLConfig;
import org.apache.jena.graph.NodeFactory;
import org.apache.jena.query.Dataset;
import org.apache.jena.query.DatasetFactory;
import org.apache.jena.riot.Lang;
import org.apache.jena.riot.RDFDataMgr;
import org.apache.jena.riot.RDFLanguages;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.DatasetGraphFactory;
import org.apache.jena.system.Txn;

import net.geoprism.geoai.explorer.eval.EvalSettings;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The in-memory test graph. Each data file is loaded once per JVM and shared
 * by every test that asks for it.
 *
 * <p>
 * Accepted formats, optionally gzipped (a {@code .gz} suffix):
 * <ul>
 * <li>N-Quads or TriG: loaded as-is, named graphs kept.</li>
 * <li>N-Triples or Turtle: loaded into the named graph given by the manifest's
 * {@code graph} field (default: the SPN graph).</li>
 * </ul>
 *
 * <p>
 * A manifest next to the file ({@code <name>.manifest.json}, with the format
 * and {@code .gz} suffixes removed) is optional. When it has
 * {@code tripleCount}, the loaded count must match, so a truncated or wrong
 * file fails fast instead of producing wrong expectations.
 */
public final class FixtureDataset
{
  public static final String              DEFAULT_GRAPH = "https://spn.geoprism.net/spn";

  private static final Map<String, Dataset> CACHE       = new ConcurrentHashMap<>();

  static
  {
    GeoSPARQLConfig.setupNoIndex();
    TextQueryPF.register();
  }

  private FixtureDataset()
  {
  }

  /**
   * The suite's dataset: {@code -Deval.dataset} when set, otherwise
   * {@link EvalSettings#DATASET_RESOURCE} on the classpath.
   *
   * @throws IllegalStateException
   *           when no data file is found
   */
  public static Dataset get()
  {
    String override = System.getProperty("eval.dataset");

    if (override != null && !override.isBlank())
    {
      return fromFile(Path.of(override));
    }

    return fromClasspath(EvalSettings.DATASET_RESOURCE);
  }

  /**
   * True when the suite's dataset file exists, without loading it.
   */
  public static boolean isAvailable()
  {
    String override = System.getProperty("eval.dataset");

    if (override != null && !override.isBlank())
    {
      return Files.isRegularFile(Path.of(override));
    }

    return FixtureDataset.class.getClassLoader().getResource(EvalSettings.DATASET_RESOURCE) != null;
  }

  public static Dataset fromClasspath(String resource)
  {
    return CACHE.computeIfAbsent("classpath:" + resource, key -> {
      try (InputStream data = open(resource))
      {
        JsonNode manifest = readManifest(manifestName(resource), true);

        return load(data, resource, manifest);
      }
      catch (IOException e)
      {
        throw new UncheckedIOException(e);
      }
    });
  }

  public static Dataset fromFile(Path file)
  {
    return CACHE.computeIfAbsent("file:" + file.toAbsolutePath(), key -> {
      try (InputStream data = new BufferedInputStream(Files.newInputStream(file)))
      {
        String name = file.getFileName().toString();
        Path manifestPath = file.resolveSibling(manifestName(name));

        JsonNode manifest = Files.isRegularFile(manifestPath) ? JsonMapper.shared().readTree(manifestPath.toFile()) : null;

        return load(data, name, manifest);
      }
      catch (IOException e)
      {
        throw new UncheckedIOException(e);
      }
    });
  }

  private static InputStream open(String resource) throws IOException
  {
    InputStream stream = FixtureDataset.class.getClassLoader().getResourceAsStream(resource);

    if (stream == null)
    {
      throw new IllegalStateException("Test data not found on the classpath: " + resource + ". Create it with scripts/llm-eval/export-spn.sh --sample (see src/test/resources/llm-eval/README.md) or pass -Deval.dataset=/path/to/spn.nq.gz");
    }

    return new BufferedInputStream(stream);
  }

  private static Dataset load(InputStream raw, String name, JsonNode manifest) throws IOException
  {
    boolean gzipped = name.endsWith(".gz");
    String baseName = gzipped ? name.substring(0, name.length() - 3) : name;

    Lang lang = RDFLanguages.filenameToLang(baseName);

    if (lang == null)
    {
      throw new IllegalStateException("Unrecognised RDF format for test data file " + name);
    }

    DatasetGraph dsg = DatasetGraphFactory.createTxnMem();

    try (InputStream data = gzipped ? new GZIPInputStream(raw, 1 << 16) : raw)
    {
      Txn.executeWrite(dsg, () -> {
        if (RDFLanguages.isQuads(lang))
        {
          RDFDataMgr.read(dsg, data, lang);
        }
        else
        {
          String graph = manifest != null && manifest.hasNonNull("graph") ? manifest.get("graph").asString() : DEFAULT_GRAPH;

          RDFDataMgr.read(dsg.getGraph(NodeFactory.createURI(graph)), data, lang);
        }
      });
    }

    long count = Txn.calculateRead(dsg, () -> {
      long total = dsg.getDefaultGraph().size();

      var names = dsg.listGraphNodes();

      while (names.hasNext())
      {
        total += dsg.getGraph(names.next()).size();
      }

      return total;
    });

    if (manifest != null && manifest.hasNonNull("tripleCount"))
    {
      long expected = manifest.get("tripleCount").asLong();

      if (expected != count)
      {
        throw new IllegalStateException("Test data " + name + " has " + count + " triples but its manifest says " + expected + ". Re-export the data or fix the manifest.");
      }
    }

    return DatasetFactory.wrap(dsg);
  }

  private static String manifestName(String dataName)
  {
    String name = dataName.endsWith(".gz") ? dataName.substring(0, dataName.length() - 3) : dataName;

    int dot = name.lastIndexOf('.');

    return (dot > 0 ? name.substring(0, dot) : name) + ".manifest.json";
  }

  private static JsonNode readManifest(String resource, boolean optional) throws IOException
  {
    try (InputStream stream = FixtureDataset.class.getClassLoader().getResourceAsStream(resource))
    {
      if (stream == null)
      {
        if (optional)
        {
          return null;
        }

        throw new IllegalStateException("Manifest not found: " + resource);
      }

      return JsonMapper.shared().readTree(stream);
    }
  }
}
