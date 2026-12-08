package net.geoprism.geoai.explorer.eval.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;

import org.apache.jena.graph.NodeFactory;
import org.apache.jena.query.Dataset;
import org.apache.jena.system.Txn;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Loading exports in the form scripts/llm-eval/export-spn.sh writes them.
 */
public class FixtureDatasetTest
{
  private static final String QUADS = """
      <https://spn.geoprism.net#A> <http://www.w3.org/2000/01/rdf-schema#label> "end." <https://spn.geoprism.net/spn> .
      <https://spn.geoprism.net#A> <https://spn.geoprism.net#GeoObject-code> "1" <https://spn.geoprism.net/spn> .
      """;

  private static final String TRIPLES = """
      <https://spn.geoprism.net#A> <http://www.w3.org/2000/01/rdf-schema#label> "end." .
      <https://spn.geoprism.net#A> <https://spn.geoprism.net#GeoObject-code> "1" .
      <https://spn.geoprism.net#B> <https://spn.geoprism.net#GeoObject-code> "2" .
      """;

  @Test
  public void loadsGzippedQuadsWithManifest(@TempDir Path dir) throws IOException
  {
    Path data = gzip(dir.resolve("spn.nq.gz"), QUADS);
    Files.writeString(dir.resolve("spn.manifest.json"), "{\"graph\":\"https://spn.geoprism.net/spn\",\"tripleCount\":2}");

    Dataset dataset = FixtureDataset.fromFile(data);

    assertEquals(2L, (long) Txn.calculateRead(dataset, () -> dataset.asDatasetGraph().getGraph(NodeFactory.createURI("https://spn.geoprism.net/spn")).size()));
  }

  @Test
  public void triplesGoIntoTheManifestGraph(@TempDir Path dir) throws IOException
  {
    Path data = gzip(dir.resolve("other.nt.gz"), TRIPLES);
    Files.writeString(dir.resolve("other.manifest.json"), "{\"graph\":\"https://example.org/g\"}");

    Dataset dataset = FixtureDataset.fromFile(data);

    assertEquals(3L, (long) Txn.calculateRead(dataset, () -> dataset.asDatasetGraph().getGraph(NodeFactory.createURI("https://example.org/g")).size()));
  }

  @Test
  public void wrongTripleCountFailsFast(@TempDir Path dir) throws IOException
  {
    Path data = gzip(dir.resolve("bad.nq.gz"), QUADS);
    Files.writeString(dir.resolve("bad.manifest.json"), "{\"tripleCount\":3}");

    IllegalStateException error = assertThrows(IllegalStateException.class, () -> FixtureDataset.fromFile(data));

    assertTrue(error.getMessage().contains("has 2 triples but its manifest says 3"));
  }

  private static Path gzip(Path file, String text) throws IOException
  {
    try (OutputStream out = new GZIPOutputStream(Files.newOutputStream(file)))
    {
      out.write(text.getBytes(StandardCharsets.UTF_8));
    }

    return file;
  }
}
