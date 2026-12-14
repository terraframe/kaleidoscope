package net.geoprism.geoai.explorer.core.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

public class UngroundedNumbersTest
{
  /** Seen in the eval: a breakdown answered with no query at all. */
  @Test
  public void findsInventedFigures()
  {
    String answer = """
        **Financial impact by structure type**

        | Scenario | Structure type | Total impact (USD) |
        |----------|----------------|-------------------|
        | [No mitigation scenario](https://spn.geoprism.net#FloodScenario-1) | Residential (RES) | $312,874,532.40 |
        |  | Commercial (COM) | $124,689,129.76 |
        |  | Public (PUB) | $0.00 |
        """;

    List<String> history = List.of("What is the financial impact of the two flood scenarios?", "The no mitigation scenario puts $442,364,313.25 at risk and the combo plan $39,189,818.01.");

    assertEquals(List.of("312,874,532.40", "124,689,129.76", "0.00"), UngroundedNumbers.find(answer, history, List.of()));
  }

  /** Seen in the eval: answered with no tool at all; the real count is 2,341. */
  @Test
  public void findsAnInventedSmallCount()
  {
    assertEquals(List.of("84"), UngroundedNumbers.find("There are **[84](https://spn.geoprism.net#ProjectArea-1)** structures in Study Area 1.", List.of("How many structures are in study area 1?"), List.of()));
    assertTrue(UngroundedNumbers.find("People over 65 are counted separately.", List.of(), List.of("A population is the sum of its under and over 65 values.")).isEmpty());
  }

  @Test
  public void acceptsNumbersRestatedFromTheConversation()
  {
    List<String> sources = List.of("The total daytime population in study area 1 is **3,668** people.");

    assertTrue(UngroundedNumbers.find("I summed the daytime populations of the structures to get 3,668 people.", sources, List.of()).isEmpty());
  }

  @Test
  public void acceptsRoundedRestatements()
  {
    List<String> sources = List.of("[{\"totalValue\":442364313.25,\"dayTotal\":3668}]");

    assertTrue(UngroundedNumbers.find("About $442 million is at risk, affecting roughly 3.7 thousand people.", sources, List.of()).isEmpty());
    assertTrue(UngroundedNumbers.find("About $442.4 million is at risk.", sources, List.of()).isEmpty());
    assertEquals(List.of("443"), UngroundedNumbers.find("About $443 million is at risk.", sources, List.of()));
  }

  /** Seen in the eval: "Which scenario is better and by how much?" */
  @Test
  public void acceptsArithmeticOnTheConversation()
  {
    List<String> conversation = List.of("- **No mitigation scenario** (code 1): **$467,563,661.16**.\n- **Combo plan scenario** (code 2): **$39,189,818.01**.", "Which scenario is better and by how much?");

    assertTrue(UngroundedNumbers.find("The Combo plan reduces the expected loss by **$428,373,843.15** ($428.4 million), or 91.6%.", conversation, List.of()).isEmpty(), "difference, its rounding and percentage");
    assertTrue(UngroundedNumbers.find("Together they put $506,753,479.17 at risk; the no mitigation scenario is 11.93 times the combo plan.", conversation, List.of()).isEmpty(), "sum and ratio");
  }

  @Test
  public void acceptsProductsAndMeans()
  {
    List<String> conversation = List.of("The study area has 1,250 structures, each worth $85,000 on average.", "And the two scenarios? No mitigation is $467,563,661.16 and combo plan $39,189,818.01.");

    assertTrue(UngroundedNumbers.find("Together the structures are worth $106,250,000.", conversation, List.of()).isEmpty(), "product");
    assertTrue(UngroundedNumbers.find("On average a scenario puts $253,376,739.59 at risk.", conversation, List.of()).isEmpty(), "mean");
  }

  @Test
  public void acceptsTheQuestionsSingleDigits()
  {
    List<String> history = List.of("The no mitigation scenario puts 3,668 people at risk.");

    assertTrue(UngroundedNumbers.find("That is 1,222.67 people per evacuation route.", "Split that across 3 evacuation routes.", history, List.of()).isEmpty(), "division by a digit of the question");
    assertTrue(UngroundedNumbers.find("Doubled, that is 7,336 people.", "What if it were 2 times as many?", history, List.of()).isEmpty(), "product with a digit of the question");
  }

  @Test
  public void doesNotUseSingleDigitsOutsideTheQuestion()
  {
    List<String> history = List.of("Option 3 puts 3,668 people at risk.");

    assertEquals(List.of("1,222.67"), UngroundedNumbers.find("That is 1,222.67 people per route.", "How many per route?", history, List.of()));
  }

  @Test
  public void doesNotCombinePromptNumbers()
  {
    List<String> prompt = List.of("For example, 1,000 versus 50.");

    assertTrue(UngroundedNumbers.find("The answer is 1,000.", List.of(), prompt).isEmpty());
    assertEquals(List.of("1,050"), UngroundedNumbers.find("The total is 1,050.", List.of(), prompt));
  }

  @Test
  public void ignoresCodeLinksAndSmallNumbers()
  {
    String answer = """
        I used this query, over 2 scenarios, for [Structure 2012X](loc:12):

        ```sparql
        PREFIX rdf: <http://www.w3.org/1999/02/22-rdf-syntax-ns#>
        SELECT (SUM(?v) AS ?total) WHERE { ?s obj:Structure-valStruct ?v } LIMIT 1000
        ```

        It reads `Structure-pop2pmu65` for each structure, using 2020 census data.
        """;

    assertTrue(UngroundedNumbers.find(answer, List.of(), List.of()).isEmpty());
  }

  @Test
  public void anAnswerWithoutNumbersIsGrounded()
  {
    assertTrue(UngroundedNumbers.find("The flood scenarios are No mitigation and Combo plan.", List.of(), List.of()).isEmpty());
    assertTrue(UngroundedNumbers.find(null, List.of(), List.of()).isEmpty());
  }
}
