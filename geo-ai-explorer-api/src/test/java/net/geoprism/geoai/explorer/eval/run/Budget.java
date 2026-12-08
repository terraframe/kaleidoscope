package net.geoprism.geoai.explorer.eval.run;

import net.geoprism.geoai.explorer.eval.EvalSettings;

/**
 * Tracks token use across the whole suite, prices it with the model's
 * {@link ModelPricing}, and says when to stop starting runs.
 */
public class Budget
{
  private final double       maxUsd;

  private final ModelPricing pricing;

  private TokenUsage         usage = TokenUsage.NONE;

  public Budget(ModelPricing pricing)
  {
    this(EvalSettings.MAX_COST_USD, pricing);
  }

  public Budget(double maxUsd, ModelPricing pricing)
  {
    this.maxUsd = maxUsd;
    this.pricing = pricing;
  }

  public synchronized void add(TokenUsage turn)
  {
    usage = usage.plus(turn);
  }

  public synchronized double spentUsd()
  {
    return pricing.cost(usage);
  }

  public synchronized boolean exhausted()
  {
    return spentUsd() >= maxUsd;
  }

  public synchronized TokenUsage usage()
  {
    return usage;
  }

  public synchronized long inputTokens()
  {
    return usage.input();
  }

  public synchronized long outputTokens()
  {
    return usage.output();
  }
}
