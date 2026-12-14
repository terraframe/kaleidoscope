package net.geoprism.geoai.explorer.core.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Section
{
  private String  name;

  private String  summary;

  private String  example;
}
