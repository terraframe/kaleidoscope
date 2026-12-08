package net.geoprism.geoai.explorer.core.service.format;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import net.geoprism.geoai.explorer.core.config.AppProperties;

/**
 * Keeps the {@link LocationHandles} of each chat session, so that handles from
 * earlier turns (which stay in the harness's conversation history) still
 * expand in later turns.
 *
 * <p>
 * Held in memory and bounded: the least recently used sessions are dropped.
 * After a restart, or on a different application instance, handles from
 * earlier turns can't be expanded; links to them degrade to plain labels.
 * </p>
 */
@Component
public class LocationHandleRegistry
{
  private static final int                   MAX_SESSIONS = 2_000;

  @Autowired
  private AppProperties                      properties;

  private final Map<String, LocationHandles> sessions     = Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75f, true)
                                                          {
                                                            private static final long serialVersionUID = 1L;

                                                            @Override
                                                            protected boolean removeEldestEntry(Map.Entry<String, LocationHandles> eldest)
                                                            {
                                                              return size() > MAX_SESSIONS;
                                                            }
                                                          });

  public LocationHandles forSession(String sessionId)
  {
    return sessions.computeIfAbsent(sessionId, id -> new LocationHandles(properties.getSparqlGraph()));
  }
}
