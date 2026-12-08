package net.geoprism.geoai.explorer.core.service.format;

import net.geoprism.geoai.explorer.core.model.PromptResponse;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessBedrockModelConfig;

/**
 * How the chat agent's final answer is requested from the model and read
 * back. Everything that has to change together when the output format changes
 * lives here: the output section of the prompt, the model settings, how tool
 * results and the model's answer are rewritten, and the parser.
 *
 * <p>
 * Selected per model by {@link ResponseFormatResolver}.
 * </p>
 */
public interface ResponseFormat
{
  /**
   * The value of the {@code bedrock.responseFormat} property which selects
   * this format.
   */
  String name();

  /**
   * The graph IRI to show in the prompt in place of {@code %2$s}.
   */
  String promptGraph(String graphIri);

  /**
   * The last step of the prompt's generation script, for example "5. Write the
   * response as the JSON object described below."
   */
  String generationStep();

  /**
   * The prompt's rules for linking location references.
   */
  String linkInstructions();

  /**
   * The prompt's description of the final response's structure.
   */
  String outputContract();

  /**
   * How the prompt's rules refer to the part of the response shown to the
   * user, for example "the text field".
   */
  String answerName();

  /**
   * The model settings for the chat harness, including the output settings this
   * format needs.
   */
  HarnessBedrockModelConfig modelConfig(String modelId);

  /**
   * New handles for one turn of the chat agent, or {@link LocationHandles#NONE}.
   * Handles only live for the turn: each turn runs in a fresh harness session
   * and earlier answers come from the browser's history, whose links are
   * shortened into the same turn's handles.
   */
  LocationHandles handles();

  /**
   * Parses the model's final message. URIs in the result are full URIs.
   */
  PromptResponse parse(String raw, LocationHandles handles);
}
