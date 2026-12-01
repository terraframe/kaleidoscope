/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.web.config;

import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Loads the users allowed to log in from a JSON array, replacing Spring Boot's
 * single <code>spring.security.user.*</code> user.
 * <p>
 * The array is set with the <code>explorer.security.users</code> property,
 * normally supplied through the <code>EXPLORER_SECURITY_USERS</code>
 * environment variable:
 *
 * <pre>
 * EXPLORER_SECURITY_USERS='[{"username":"admin","password":"secret"},{"username":"alice","password":"{bcrypt}$2a$10$..."}]'
 * </pre>
 *
 * A password may be plain text or prefixed with its encoding id (e.g.
 * <code>{bcrypt}</code>); plain text passwords are stored as
 * <code>{noop}</code>.
 */
@Configuration
@Profile("!dev")
public class UsersSecurityConfig
{
  private static final Logger logger   = LoggerFactory.getLogger(UsersSecurityConfig.class);

  private static final String PROPERTY = "explorer.security.users";

  @Bean
  public UserDetailsService userDetailsService(@Value("${" + PROPERTY + ":}") String json)
  {
    Map<String, UserDetails> users = readUsers(json);

    logger.info("Loaded {} user(s) from [{}]", users.size(), PROPERTY);

    return new InMemoryUserDetailsManager(users.values());
  }

  static Map<String, UserDetails> readUsers(String json)
  {
    if (json == null || json.isBlank())
    {
      throw new IllegalStateException("The [" + PROPERTY + "] property (or EXPLORER_SECURITY_USERS environment variable) must be set to a JSON array of users, e.g. [{\"username\":\"admin\",\"password\":\"secret\"}]");
    }

    JsonNode array;

    try
    {
      array = JsonMapper.builder().build().readTree(json);
    }
    catch (JacksonException e)
    {
      // Don't include the exception message: it can echo the passwords
      throw new IllegalStateException("The [" + PROPERTY + "] property is not valid JSON");
    }

    if (!array.isArray() || array.isEmpty())
    {
      throw new IllegalStateException("The [" + PROPERTY + "] property must be a non-empty JSON array of users");
    }

    Map<String, UserDetails> users = new LinkedHashMap<>();

    for (int i = 0; i < array.size(); i++)
    {
      JsonNode node = array.get(i);
      String username = text(node, "username");
      String password = text(node, "password");

      if (username.isEmpty() || password.isEmpty())
      {
        throw new IllegalStateException("User " + i + " in the [" + PROPERTY + "] property requires a username and password");
      }

      if (users.containsKey(username))
      {
        throw new IllegalStateException("Duplicate user [" + username + "] in the [" + PROPERTY + "] property");
      }

      if (!password.startsWith("{"))
      {
        password = "{noop}" + password;
      }

      users.put(username, User.withUsername(username).password(password).roles("USER").build());
    }

    return users;
  }

  private static String text(JsonNode node, String field)
  {
    JsonNode value = node.isObject() ? node.get(field) : null;

    return value != null && value.isString() ? value.asString().trim() : "";
  }
}
