package net.geoprism.geoai.explorer.eval.run;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

public class ModelPricingTest
{
  @Test
  public void gptOssPrices()
  {
    ModelPricing pricing = ModelPricing.forModel("openai.gpt-oss-120b-1:0");

    // 1M input at $0.15 + 1M output at $0.60
    assertEquals(0.75, pricing.cost(new TokenUsage(1_000_000, 1_000_000, 0, 0)), 1e-9);
  }

  @Test
  public void terraPricesEveryTokenKind()
  {
    ModelPricing pricing = ModelPricing.forModel("us.openai.gpt-5.6-terra");

    // $2.20 input + $13.20 output + $0.22 cache read + $2.75 cache write
    assertEquals(18.37, pricing.cost(new TokenUsage(1_000_000, 1_000_000, 1_000_000, 1_000_000)), 1e-9);
  }

  @Test
  public void otherModelsAreRefused()
  {
    IllegalStateException e = assertThrows(IllegalStateException.class, () -> ModelPricing.forModel("anthropic.claude-something"));

    assertTrue(e.getMessage().contains("openai.gpt-oss-120b-1:0"), e.getMessage());
  }

  @Test
  public void otherRegionsAreRefused()
  {
    ModelPricing.checkRegion("us-west-2");

    assertThrows(IllegalStateException.class, () -> ModelPricing.checkRegion("us-east-1"));
  }

  @Test
  public void cacheTokensWithoutCachePriceFail()
  {
    ModelPricing pricing = ModelPricing.forModel("openai.gpt-oss-120b-1:0");

    assertThrows(IllegalStateException.class, () -> pricing.cost(new TokenUsage(100, 100, 50, 0)));
  }
}
