package net.geoprism.geoai.explorer.core.service.format;

import java.util.List;
import java.util.Locale;

import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import net.geoprism.geoai.explorer.core.config.AppProperties;
import net.geoprism.geoai.explorer.core.model.GenericRestException;

/**
 * Picks the chat agent's {@link ResponseFormat}.
 *
 * <p>
 * The {@code bedrock.responseFormat} property selects a format by name
 * ({@code json} or {@code sectioned}). When it is blank or {@code auto}, the
 * format is chosen from the model: gpt-oss models get {@code sectioned}, every
 * other model gets {@code json}.
 * </p>
 */
@Component
public class ResponseFormatResolver
{
  public static final String   AUTO = "auto";

  @Autowired
  private AppProperties        properties;

  @Autowired
  private List<ResponseFormat> formats;

  public ResponseFormat get()
  {
    String configured = properties.getResponseFormat();

    String name = StringUtils.isBlank(configured) || AUTO.equalsIgnoreCase(configured.trim()) ? forModel(properties.getBedrockModel()) : configured.trim();

    return formats.stream() //
        .filter(format -> format.name().equalsIgnoreCase(name)) //
        .findFirst() //
        .orElseThrow(() -> new GenericRestException("Unknown bedrock.responseFormat [" + name + "]. Expected one of: auto, " + String.join(", ", formats.stream().map(ResponseFormat::name).toList())));
  }

  static String forModel(String modelId)
  {
    if (modelId != null && modelId.toLowerCase(Locale.ROOT).contains("gpt-oss"))
    {
      return SectionedResponseFormat.NAME;
    }

    return StructuredJsonResponseFormat.NAME;
  }
}
