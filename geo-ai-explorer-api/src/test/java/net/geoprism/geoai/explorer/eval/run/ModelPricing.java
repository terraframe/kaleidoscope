package net.geoprism.geoai.explorer.eval.run;

import java.util.Map;

/**
 * On-demand prices, in USD per million tokens, for the models the suite can
 * evaluate. Any other model is refused before a single call is made, so a
 * report never shows a cost worked out from the wrong prices.
 *
 * <p>
 * Prices are for us-west-2 (the region the harness runs in), taken from the
 * AWS Price List API on 2026-12-08. To refresh them:
 *
 * <pre>
 * # gpt-oss-120b: service AmazonBedrock, model "gpt-oss-120b"
 * aws pricing get-products --region us-east-1 --service-code AmazonBedrock \
 *   --filters Type=TERM_MATCH,Field=regionCode,Value=us-west-2 Type=TERM_MATCH,Field=model,Value=gpt-oss-120b
 *
 * # GPT-5.6 Terra: service AmazonBedrockFoundationModels, model "OpenAI GPT-5.6 Terra"
 * aws pricing get-products --region us-east-1 --service-code AmazonBedrockFoundationModels \
 *   --filters Type=TERM_MATCH,Field=regionCode,Value=us-west-2 Type=TERM_MATCH,Field=model,Value="OpenAI GPT-5.6 Terra"
 * </pre>
 *
 * Not included: AgentCore runtime charges, and Terra's long-context rates,
 * which apply only to requests far larger than the suite sends (the history
 * is capped at 40 messages / 40k characters).
 *
 * @param cacheReadUsdPerMTok
 *          null when the model has no prompt cache pricing; reported cache
 *          tokens then make {@link #cost} fail instead of guessing
 */
public record ModelPricing(String modelId, String priceSource, double inputUsdPerMTok, double outputUsdPerMTok, Double cacheReadUsdPerMTok, Double cacheWriteUsdPerMTok)
{
  public static final String                    REGION = "us-west-2";

  private static final Map<String, ModelPricing> MODELS = Map.of( //
      // Usage types USW2-gpt-oss-120b-input-tokens / -output-tokens. No cache prices.
      "openai.gpt-oss-120b-1:0", new ModelPricing("openai.gpt-oss-120b-1:0", "AmazonBedrock gpt-oss-120b, standard on-demand", 0.15, 0.60, null, null), //
      // The us. geographic inference profile is billed at the "standard" rate
      // (USW2_input_tokens_standard etc.), not "global_standard". The cache
      // write rate is the 30-minute cache.
      "us.openai.gpt-5.6-terra", new ModelPricing("us.openai.gpt-5.6-terra", "AmazonBedrockFoundationModels OpenAI GPT-5.6 Terra, standard", 2.20, 13.20, 0.22, 2.75));

  /**
   * The prices for a model, or an error naming the models that have prices.
   */
  public static ModelPricing forModel(String modelId)
  {
    ModelPricing pricing = MODELS.get(modelId);

    if (pricing == null)
    {
      throw new IllegalStateException("No prices for model '" + modelId + "'. The evaluation suite supports " + MODELS.keySet() + "; add the model's prices to ModelPricing to evaluate it.");
    }

    return pricing;
  }

  /**
   * The prices are for {@link #REGION}; refuses any other region.
   */
  public static void checkRegion(String region)
  {
    if (!REGION.equals(region))
    {
      throw new IllegalStateException("Model prices are for " + REGION + " but the harness region is " + region + ". Add prices for " + region + " to ModelPricing.");
    }
  }

  /**
   * A flat price with no cache pricing, for tests.
   */
  public static ModelPricing flat(double inputUsdPerMTok, double outputUsdPerMTok)
  {
    return new ModelPricing("test", "test", inputUsdPerMTok, outputUsdPerMTok, null, null);
  }

  public double cost(TokenUsage usage)
  {
    double cost = usage.input() / 1e6 * inputUsdPerMTok + usage.output() / 1e6 * outputUsdPerMTok;

    cost += cacheCost("cache read", usage.cacheRead(), cacheReadUsdPerMTok);
    cost += cacheCost("cache write", usage.cacheWrite(), cacheWriteUsdPerMTok);

    return cost;
  }

  private double cacheCost(String kind, long tokens, Double usdPerMTok)
  {
    if (tokens == 0)
    {
      return 0;
    }

    if (usdPerMTok == null)
    {
      throw new IllegalStateException(modelId + " reported " + tokens + " " + kind + " tokens, but ModelPricing has no " + kind + " price for it");
    }

    return tokens / 1e6 * usdPerMTok;
  }
}
