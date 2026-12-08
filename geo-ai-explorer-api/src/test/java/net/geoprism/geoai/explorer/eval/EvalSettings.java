package net.geoprism.geoai.explorer.eval;

import java.util.Map;

/**
 * Fixed settings for the LLM evaluation suite. Change a value here and re-run
 * to evaluate a different model or budget.
 *
 * Secrets and environment-specific values (harness ARN, region, credentials)
 * are never set here: they come from environment variables or from the
 * git-ignored file named by {@link #CONFIG_FILE}.
 */
public final class EvalSettings
{
  /**
   * The Bedrock model the chat harness runs with, unless {@code -Deval.model}
   * names another. Written into the {@code bedrock.model} property for the
   * test context. Only models with prices in
   * {@link net.geoprism.geoai.explorer.eval.run.ModelPricing} can run:
   * {@code openai.gpt-oss-120b-1:0} and {@code us.openai.gpt-5.6-terra}.
   */
  public static final String              DEFAULT_MODEL_ID      = "openai.gpt-oss-120b-1:0";

  /**
   * The model that grades {@code judge} checks. Kept separate from
   * {@link #modelId()} so that changing the model under test doesn't change the
   * grader. Leave blank to skip judge checks.
   */
  public static final String              JUDGE_MODEL_ID        = "";

  /**
   * When false, judge results are reported but never fail a turn.
   */
  public static final boolean             JUDGE_BLOCKING        = false;

  /**
   * How many times each scenario runs, unless its category or the scenario
   * overrides it.
   */
  public static final int                 REPETITIONS           = 5;

  /**
   * Repetitions by category. Report-only categories need fewer runs: they
   * show a trend, they don't decide anything.
   */
  public static final Map<String, Integer> CATEGORY_REPETITIONS = Map.of( //
      "repro", 3, //
      "stress", 3);

  /**
   * How many scenarios run at once. Every chat turn runs in a fresh harness
   * session and is sent its history, so runs share no state. Lower this if
   * Bedrock starts throttling. Override with {@code -Deval.parallelism=N}.
   */
  public static final int                 PARALLELISM           = 8;

  /**
   * Stop starting new runs once the estimated spend reaches this amount.
   */
  public static final double              MAX_COST_USD          = 25.0;

  /**
   * A turn slower than this fails the latency check.
   */
  public static final int                 MAX_TURN_SECONDS      = 90;

  /**
   * A SPARQL query the model writes is cancelled after this long, and the
   * tool returns an error to the model. The in-memory test graph has no
   * server-side timeout of its own.
   */
  public static final int                 QUERY_TIMEOUT_SECONDS = 60;

  /**
   * Stop starting new runs of a scenario after this long.
   */
  public static final int                 MAX_SCENARIO_MINUTES  = 30;

  /**
   * Default numeric tolerance for numbers checks, as a fraction of the
   * expected value.
   */
  public static final double              DEFAULT_TOLERANCE     = 0.005;

  /**
   * Pass-rate thresholds by scenario category (the scenario's top-level
   * folder). A scenario file can override its threshold with
   * {@code passRate}. A threshold of 0 means report only.
   */
  public static final Map<String, Double> CATEGORY_PASS_RATE    = Map.of( //
      "demo", 1.0, //
      "capability", 0.9, //
      "repro", 0.0, //
      "stress", 0.0);

  public static final double              DEFAULT_PASS_RATE     = 0.9;

  /**
   * Classpath folder holding scenarios, reference queries and test data.
   */
  public static final String              RESOURCE_ROOT         = "llm-eval";

  /**
   * Default test data file on the classpath, under {@link #RESOURCE_ROOT}: a
   * committed 10% sample of the SPN, made by {@code export-spn.sh --sample}.
   * Override with {@code -Deval.dataset=/path/to/file}, for example the full
   * export, {@code data/spn.nq.gz} (git-ignored).
   */
  public static final String              DATASET_RESOURCE      = RESOURCE_ROOT + "/data/spn-sample.nq.gz";

  /**
   * Git-ignored properties file, relative to the API module, holding the
   * harness ARN, region and credentials. Override with
   * {@code -Deval.config=/path/to/file}. Environment variables such as
   * {@code BEDROCK_CHAT_AGENT_HARNESSARN} work too.
   */
  public static final String              CONFIG_FILE           = "llm-eval.properties";

  /**
   * Where reports are written, relative to the API module.
   */
  public static final String              OUTPUT_DIR            = "target/llm-eval";

  private EvalSettings()
  {
  }

  /**
   * Scenarios selected by a tier name, for {@code -Deval.tier}:
   * <ul>
   * <li>{@code smoke}: demo and capability scenarios, once each. A few
   * minutes; run before a demo or after a prompt change.</li>
   * <li>{@code full} (the default): every scenario at its usual
   * repetitions.</li>
   * </ul>
   */
  public static final Map<String, String>  TIER_SCENARIOS       = Map.of( //
      "smoke", "demo/*,capability/*", //
      "full", "");

  public static final Map<String, Integer> TIER_REPETITIONS     = Map.of("smoke", 1);

  public static double passRateFor(String category)
  {
    return CATEGORY_PASS_RATE.getOrDefault(category, DEFAULT_PASS_RATE);
  }

  public static int repetitionsFor(String category)
  {
    Integer tier = TIER_REPETITIONS.get(tier());

    if (tier != null)
    {
      return tier;
    }

    return CATEGORY_REPETITIONS.getOrDefault(category, REPETITIONS);
  }

  /**
   * The tier from {@code -Deval.tier}, {@code full} when unset.
   */
  public static String tier()
  {
    String tier = System.getProperty("eval.tier");

    if (tier == null || tier.isBlank())
    {
      return "full";
    }

    if (!TIER_SCENARIOS.containsKey(tier))
    {
      throw new IllegalStateException("Unknown eval.tier '" + tier + "'; use one of " + TIER_SCENARIOS.keySet());
    }

    return tier;
  }

  /**
   * The scenario filter: {@code -Deval.scenarios} when set, else the tier's.
   * Null selects every scenario.
   */
  public static String scenarioFilter()
  {
    String explicit = System.getProperty("eval.scenarios");

    if (explicit != null && !explicit.isBlank())
    {
      return explicit;
    }

    String filter = TIER_SCENARIOS.get(tier());

    return filter.isBlank() ? null : filter;
  }

  /**
   * The model under test: {@code -Deval.model}, else {@link #DEFAULT_MODEL_ID}.
   */
  public static String modelId()
  {
    String model = System.getProperty("eval.model");

    return model == null || model.isBlank() ? DEFAULT_MODEL_ID : model.trim();
  }

  public static int parallelism()
  {
    return Math.max(1, Integer.getInteger("eval.parallelism", PARALLELISM));
  }
}
