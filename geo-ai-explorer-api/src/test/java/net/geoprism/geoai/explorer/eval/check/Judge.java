package net.geoprism.geoai.explorer.eval.check;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.bedrockruntime.BedrockRuntimeClient;
import software.amazon.awssdk.services.bedrockruntime.model.ContentBlock;
import software.amazon.awssdk.services.bedrockruntime.model.ConversationRole;
import software.amazon.awssdk.services.bedrockruntime.model.ConverseResponse;
import software.amazon.awssdk.services.bedrockruntime.model.InferenceConfiguration;
import software.amazon.awssdk.services.bedrockruntime.model.Message;
import software.amazon.awssdk.services.bedrockruntime.model.SystemContentBlock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Grades an answer against a rubric written in a scenario. Used for wording
 * and quality ("explains the method"), never for numbers: numbers checks
 * handle those exactly.
 */
public interface Judge
{
  record Verdict(boolean pass, String reason)
  {
  }

  /**
   * @param question
   *          the user's message
   * @param answer
   *          the agent's answer
   * @param evidence
   *          the tool calls and results the agent saw, summarised
   * @param rubric
   *          what a passing answer does
   */
  Verdict grade(String question, String answer, String evidence, String rubric);

  /**
   * A judge backed by a Bedrock model through the Converse API.
   */
  final class BedrockJudge implements Judge
  {
    private static final String  SYSTEM = """
        You grade answers from a data assistant for a flood-risk study. You get the user's question, the assistant's answer, \
        the data the assistant retrieved, and a rubric. Decide only whether the answer meets the rubric. Do not grade style \
        beyond the rubric. Reply with a single JSON object and nothing else: {"pass": true|false, "reason": "<one sentence>"}""";

    private static final Pattern JSON   = Pattern.compile("\\{[\\s\\S]*\\}");

    private final BedrockRuntimeClient client;

    private final String               modelId;

    public BedrockJudge(String modelId, Region region, AwsCredentialsProvider credentials)
    {
      this.modelId = modelId;
      this.client = BedrockRuntimeClient.builder().region(region).credentialsProvider(credentials).build();
    }

    @Override
    public Verdict grade(String question, String answer, String evidence, String rubric)
    {
      String prompt = """
          Question:
          %s

          Answer:
          %s

          Data retrieved by the assistant:
          %s

          Rubric:
          %s
          """.formatted(question, answer, evidence, rubric);

      ConverseResponse response = client.converse(request -> request //
          .modelId(modelId) //
          .system(SystemContentBlock.fromText(SYSTEM)) //
          .messages(Message.builder().role(ConversationRole.USER).content(ContentBlock.fromText(prompt)).build()) //
          .inferenceConfig(InferenceConfiguration.builder().temperature(0f).maxTokens(400).build()));

      String text = response.output().message().content().stream() //
          .filter(block -> block.text() != null) //
          .map(ContentBlock::text) //
          .reduce("", String::concat);

      return parse(text);
    }

    static Verdict parse(String text)
    {
      Matcher matcher = JSON.matcher(text);

      if (matcher.find())
      {
        try
        {
          JsonNode node = JsonMapper.shared().readTree(matcher.group());

          return new Verdict(node.path("pass").asBoolean(false), node.path("reason").asString(""));
        }
        catch (RuntimeException e)
        {
          // fall through
        }
      }

      return new Verdict(false, "Judge reply was not JSON: " + text);
    }
  }
}
