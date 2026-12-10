package net.geoprism.geoai.explorer.core.service.format;

import java.util.List;

import org.springframework.stereotype.Component;

import net.geoprism.geoai.explorer.core.model.PromptResponse;
import software.amazon.awssdk.core.document.Document;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessBedrockApiFormat;
import software.amazon.awssdk.services.bedrockagentcore.model.HarnessBedrockModelConfig;
import tools.jackson.databind.json.JsonMapper;

/**
 * The final answer is a JSON object, enforced with Converse structured output.
 * Location links use full URIs. Works with models that follow structured
 * output reliably (the GPT-5.x and GPT-6.x models).
 */
@Component
public class StructuredJsonResponseFormat implements ResponseFormat
{
  public static final String NAME = "json";

  @Override
  public String name()
  {
    return NAME;
  }

  @Override
  public String promptGraph(String graphIri)
  {
    return graphIri;
  }

  @Override
  public String generationStep()
  {
    return "5. Write the response as the JSON object described below.";
  }

  @Override
  public String linkInstructions()
  {
    return """
        ALWAYS link your location references:
        You will be given a concrete list of types.  There are two types data in the system: 
        - Concept data - Classification information about different types of concepts.  For instance, types of structures or types of water bodies.
        - Spatial data - The instance data for these types are called Geo-Objects or locations. If your response mentions or otherwise references a specific location (this includes listing the object's code or label, even in a table), you must always wrap that mention in a markdown-formatted link where the link target is the full URI of the location (no prefixes). Do not link to objects which are not locations.""";
  }

  @Override
  public String outputContract()
  {
    return """
        Your final response is a JSON object with these fields:
        - text: The answer shown to the user, formatted as markdown. All of the rules for your final response below apply to this field.
        - ambiguous: true only when the name resolution tool returned more than one plausible match (see the name_resolution rules) and you are asking the user to choose between them. Otherwise false.
        - location: Optional. Name of the ambiguous location. Must be specified if ambiguous is true.
        - mapStatement: Optional. The SPARQL statement that lets the user visually audit your answer on a map, as described in the 'Map Statement' section. Required when your answer lists, describes or was computed from locations and the result is not ambiguous. Omit it otherwise, or for a question that compares or contrasts results (see the 'Map Statement' section).
        - reasoning: Optional. Brief notes on how you produced the answer, such as the calculations you performed. Never put any part of the answer itself here.""";
  }

  @Override
  public String answerName()
  {
    return "the text field";
  }

  @Override
  public HarnessBedrockModelConfig modelConfig(String modelId)
  {
    String schema = JsonMapper.shared()
        .writeValueAsString(Document.mapBuilder() //
            .putString("type", "object") //
            .putBoolean("additionalProperties", false) //
            .putDocument("properties", Document.mapBuilder() //
                .putDocument("text", Document.mapBuilder() //
                    .putString("type", "string") //
                    .putString("description", "The final response to the user, formatted as markdown") //
                    .build()) //
                .putDocument("ambiguous", Document.mapBuilder() //
                    .putString("type", "boolean") //
                    .putString("description", "true only when the name resolution tool returned more than one plausible match (see the name_resolution rules) and you are asking the user to choose between them. Otherwise false.") //
                    .build()) //
                .putDocument("location", Document.mapBuilder() //
                    .putString("type", "string") //
                    .putString("description", "Optional. Name of the ambiguous location.  Must be specified if ambiguous is true.") //
                    .build()) //
                .putDocument("mapStatement", Document.mapBuilder() //
                    .putString("type", "string") //
                    .putString("description", "Optional. The SPARQL statement that lets the user visually audit your answer on a map, as described in the 'Map Statement' section. Required when your answer lists, describes or was computed from locations and the result is not ambiguous. Omit it otherwise, or for a question that compares or contrasts results (see the 'Map Statement' section).") //
                    .build()) //
                .putDocument("reasoning", Document.mapBuilder() //
                    .putString("type", "string") //
                    .putString("description", "Optional reasoning information from the agent about how the response was produced.") //
                    .build()) //
                .build()) //
            .putList("required", List.of(Document.fromString("text"), Document.fromString("ambiguous"))) //
            .build()
            .unwrap());

    Document outputSchema = Document.mapBuilder() //
        .putString("type", "json_schema") //
        .putDocument("structure", Document.mapBuilder() //
            .putDocument("jsonSchema", Document.mapBuilder() //
                .putString("name", "MessageResult") //
                .putString("description", "Structure for the chat response message") //
                .putString("schema", schema) //
                .build()) //
            .build()) //
        .build();

    return HarnessBedrockModelConfig.builder() //
        .modelId(modelId) //
        .apiFormat(HarnessBedrockApiFormat.CONVERSE_STREAM) //
        .additionalParams(Document.mapBuilder() //
            .putDocument("additionalModelRequestFields", Document.mapBuilder() //
                .putDocument("text", Document.mapBuilder() //
                    .putDocument("format", Document.mapBuilder() //
                        .putBoolean("strict", true)
                        .build())
                    .build())
                .build()) //
            .putDocument("outputConfig", Document.mapBuilder() //
                .putDocument("textFormat", outputSchema)
                .build()) //
            .build()) //
        .build();
  }

  @Override
  public LocationHandles handles()
  {
    return LocationHandles.NONE;
  }

  @Override
  public PromptResponse parse(String raw, LocationHandles handles)
  {
    return JsonMapper.shared().readerFor(PromptResponse.class).readValue(raw);
  }
}
