package net.geoprism.geoai.explorer.eval.data;

import java.util.function.Supplier;

import org.apache.jena.query.ARQ;
import org.apache.jena.query.Dataset;
import org.apache.jena.rdfconnection.RDFConnection;

import net.geoprism.geoai.explorer.eval.EvalSettings;

import net.geoprism.geoai.explorer.core.service.GraphQueryService;

/**
 * Runs every query against an in-memory dataset instead of the remote Jena
 * server. Everything except the connection is the production code, including
 * the query rewriting and result conversion, and {@code BasicSearchService}
 * picks this connection up through {@link #createConnection()} as well.
 */
public class FixtureGraphQueryService extends GraphQueryService
{
  private final Supplier<Dataset> dataset;

  private final long              timeoutMillis;

  public FixtureGraphQueryService(Supplier<Dataset> dataset)
  {
    this(dataset, EvalSettings.QUERY_TIMEOUT_SECONDS * 1000L);
  }

  /**
   * @param timeoutMillis
   *          how long a query may run before it is cancelled. A server such
   *          as Fuseki stops a runaway query; an in-memory dataset doesn't, so
   *          without this a query the model writes with an accidental cross
   *          join runs forever and the whole suite hangs.
   */
  public FixtureGraphQueryService(Supplier<Dataset> dataset, long timeoutMillis)
  {
    this.dataset = dataset;
    this.timeoutMillis = timeoutMillis;
  }

  @Override
  public RDFConnection createConnection()
  {
    Dataset data = dataset.get();

    // Read by every query run on this dataset: a cancelled query throws
    // QueryCancelledException, which the tool returns to the model as an error.
    data.getContext().set(ARQ.queryTimeout, Long.toString(timeoutMillis));

    return RDFConnection.connect(data);
  }
}
