package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class ReportSectionHeadingTest
{
  private static final String NED = "National Economic Development (NED) Analysis";

  @Test
  public void testDropsLeakedReasoning()
  {
    // Real gpt-oss output: reasoning leaked, ending on the heading's line
    String section = """
        It seems the tool is failing. We'll proceed with those descriptions.
        Let's craft.# National Economic Development (NED) Analysis
        The NED analysis evaluates each scenario.""";

    assertEquals("# National Economic Development (NED) Analysis\nThe NED analysis evaluates each scenario.", BedrockService.stripBeforeHeading(section, NED));
  }

  @Test
  public void testKeepsCleanSection()
  {
    String section = "## National Economic Development (NED) Analysis\nPlan 2b has the highest net benefits.";

    assertEquals(section, BedrockService.stripBeforeHeading(section, NED));
  }

  @Test
  public void testKeepsSectionWithoutHeading()
  {
    String section = "Plan 2b has the highest net benefits.";

    assertEquals(section, BedrockService.stripBeforeHeading(section, NED));
  }

  @Test
  public void testToleratesBoldHeading()
  {
    String section = "Now write it.\n## **National Economic Development (NED) Analysis**\nText.";

    assertEquals("## **National Economic Development (NED) Analysis**\nText.", BedrockService.stripBeforeHeading(section, NED));
  }
}
