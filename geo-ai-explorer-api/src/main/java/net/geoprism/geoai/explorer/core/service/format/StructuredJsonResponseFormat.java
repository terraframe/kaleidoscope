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
        You will be given a concrete list of types. The instance data for these types are called Geo-Objects or locations. If your response mentions or otherwise references a specific location (this includes listing the object's code or label, even in a table), you must always wrap that mention in a markdown-formatted link where the link target is the full URI of the location (no prefixes). Do not link to objects which are not locations.""";
  }

  @Override
  public String outputContract()
  {
    return """
        Your final response is a JSON object with these fields:
        - text: The answer shown to the user, formatted as markdown. All of the rules for your final response below apply to this field.
        - mapIt: true only when the text describes the result set returned by a single invocation of the query tool and that result set contains locations that can be drawn on a map (for example, "200 land parcels are at risk under the No Mitigation scenario"). Set it to false when the text is about a single object, even if you found that object with a SPARQL query.
        - ambiguous: true only when the name resolution tool returned more than one possible match and you are asking the user to choose between them. Otherwise false.
        - mapStatement: The SPARQL statement that lets the user visually audit your answer on a map, as described in the 'Map Statement' section. Required whenever 'mapIt' is true. Omit it otherwise.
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
                    .putString("description", "true only when the name resolution tool returned more than one possible match and you are asking the user to choose between them. Otherwise false.") //
                    .build()) //
                .putDocument("mapIt", Document.mapBuilder() //
                    .putString("type", "boolean") //
                    .putString("description", "true only when the text describes the result set returned by a single invocation of the SPARQL query tool and that result set contains locations that can be drawn on a map (for example, \"200 land parcels are at risk under the No Mitigation scenario\"). Set it to false when the text is about a single object, even if you found that object with a SPARQL query.") //
                    .build()) //
                .putDocument("mapStatement", Document.mapBuilder() //
                    .putString("type", "string") //
                    .putString("description", "Required whenever mapIt is true, and omitted otherwise: a SPARQL SELECT statement, which you do not execute, that allows the end user to audit the results visually on a map by querying the lowest-level objects the answer is based on. It must select ?uri ?type ?code ?label ?wkt, retrieving ?wkt in an OPTIONAL block.") //
                    .build()) //
                .putDocument("reasoning", Document.mapBuilder() //
                    .putString("type", "string") //
                    .putString("description", "Optional reasoning information from the agent about how the response was produced.") //
                    .build()) //
                .build()) //
            .putList("required", List.of(Document.fromString("text"), Document.fromString("ambiguous"), Document.fromString("mapIt"))) //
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
  public LocationHandles handles(String sessionId)
  {
    return LocationHandles.NONE;
  }

  @Override
  public PromptResponse parse(String raw, LocationHandles handles)
  {
    return JsonMapper.shared().readerFor(PromptResponse.class).readValue(raw);
  }
}
