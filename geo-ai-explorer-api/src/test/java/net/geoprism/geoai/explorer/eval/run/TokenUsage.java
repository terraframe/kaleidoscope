package net.geoprism.geoai.explorer.eval.run;

/**
 * Tokens reported by Bedrock, by kind. Each kind is billed at its own price.
 * Cache reads and writes are reported separately from {@code input}, as the
 * harness's usage event does.
 */
public record TokenUsage(long input, long output, long cacheRead, long cacheWrite)
{
  public static final TokenUsage NONE = new TokenUsage(0, 0, 0, 0);

  public TokenUsage plus(TokenUsage other)
  {
    return new TokenUsage(input + other.input, output + other.output, cacheRead + other.cacheRead, cacheWrite + other.cacheWrite);
  }

  public static long orZero(Integer value)
  {
    return value == null ? 0 : value;
  }
}
