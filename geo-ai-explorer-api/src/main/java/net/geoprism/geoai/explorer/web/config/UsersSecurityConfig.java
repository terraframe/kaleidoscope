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
 * Loads the users allowed to log in, replacing Spring Boot's single
 * <code>spring.security.user.*</code> user.
 * <p>
 * Users are read from the first of these that is set:
 * <ol>
 * <li><code>explorer.security.users</code> (environment variable
 * <code>EXPLORER_SECURITY_USERS</code>): a JSON array of users. This is the
 * intended way to configure users.</li>
 * <li><code>spring.security.user.name</code> (environment variable
 * <code>SPRING_SECURITY_USER_NAME</code>), <b>if its value is a JSON array</b>
 * of users. See the note below.</li>
 * <li><code>spring.security.user.name</code> and
 * <code>spring.security.user.password</code> (<code>SPRING_SECURITY_USER_NAME</code>
 * and <code>SPRING_SECURITY_USER_PASSWORD</code>) as a single user: how the app
 * was configured before users were supported.</li>
 * </ol>
 * The JSON array looks like this:
 *
 * <pre>
 * EXPLORER_SECURITY_USERS='[{"username":"admin","password":"secret"},{"username":"alice","password":"{bcrypt}$2a$10$..."}]'
 * </pre>
 *
 * A password may be plain text or prefixed with its encoding id (e.g.
 * <code>{bcrypt}</code>); plain text passwords are stored as
 * <code>{noop}</code>.
 * <p>
 * <b>HACK (option 2):</b> on CWBI the container's environment is managed by the
 * platform, and the only secret it already injects for login is the old
 * <code>SPRING_SECURITY_USER_NAME</code> / <code>SPRING_SECURITY_USER_PASSWORD</code>
 * pair. Getting a new <code>EXPLORER_SECURITY_USERS</code> secret added there is
 * not currently possible, so the existing <code>SPRING_SECURITY_USER_NAME</code>
 * secret may instead hold the JSON array of users. Despite its name, that
 * variable then holds every user, and <code>SPRING_SECURITY_USER_PASSWORD</code>
 * is ignored. Spring Boot's own use of these properties is unaffected: it only
 * creates its default user when no {@link UserDetailsService} bean exists, and
 * this class defines one. Once <code>EXPLORER_SECURITY_USERS</code> can be set
 * on CWBI, move the JSON there and put <code>SPRING_SECURITY_USER_NAME</code>
 * back to a plain username (or remove it).
 */
@Configuration
@Profile("!dev")
public class UsersSecurityConfig
{
  private static final Logger logger            = LoggerFactory.getLogger(UsersSecurityConfig.class);

  private static final String PROPERTY          = "explorer.security.users";

  private static final String LEGACY_USERNAME   = "spring.security.user.name";

  private static final String LEGACY_PASSWORD   = "spring.security.user.password";

  @Bean
  public UserDetailsService userDetailsService( //
      @Value("${" + PROPERTY + ":}") String json, //
      @Value("${" + LEGACY_USERNAME + ":}") String legacyUsername, //
      @Value("${" + LEGACY_PASSWORD + ":}") String legacyPassword)
  {
    return new InMemoryUserDetailsManager(resolveUsers(json, legacyUsername, legacyPassword).values());
  }

  /**
   * Picks the source of users, in the order described on the class.
   */
  static Map<String, UserDetails> resolveUsers(String json, String legacyUsername, String legacyPassword)
  {
    if (json != null && !json.isBlank())
    {
      Map<String, UserDetails> users = readUsers(json, PROPERTY);

      logger.info("Loaded {} user(s) from [{}]", users.size(), PROPERTY);

      return users;
    }

    String username = legacyUsername == null ? "" : legacyUsername.trim();

    // HACK (option 2 on the class): the old username secret holding the JSON
    // array of users, because it's the only login secret CWBI injects today.
    if (username.startsWith("["))
    {
      Map<String, UserDetails> users = readUsers(username, LEGACY_USERNAME);

      logger.info("Loaded {} user(s) from [{}] (holding a JSON array of users)", users.size(), LEGACY_USERNAME);

      return users;
    }

    if (!username.isEmpty())
    {
      String password = legacyPassword == null ? "" : legacyPassword.trim();

      if (password.isEmpty())
      {
        throw new IllegalStateException("The [" + LEGACY_USERNAME + "] property is set but [" + LEGACY_PASSWORD + "] is not");
      }

      Map<String, UserDetails> users = new LinkedHashMap<>();
      users.put(username, user(username, password));

      logger.info("Loaded 1 user from [{}] and [{}]", LEGACY_USERNAME, LEGACY_PASSWORD);

      return users;
    }

    throw new IllegalStateException("No users are configured. Set the [" + PROPERTY + "] property (or EXPLORER_SECURITY_USERS environment variable) to a JSON array of users, e.g. [{\"username\":\"admin\",\"password\":\"secret\"}], or set [" + LEGACY_USERNAME + "] and [" + LEGACY_PASSWORD + "].");
  }

  static Map<String, UserDetails> readUsers(String json)
  {
    return readUsers(json, PROPERTY);
  }

  /**
   * @param source The property the JSON came from, for error messages.
   */
  static Map<String, UserDetails> readUsers(String json, String source)
  {
    if (json == null || json.isBlank())
    {
      throw new IllegalStateException("The [" + source + "] property must be set to a JSON array of users, e.g. [{\"username\":\"admin\",\"password\":\"secret\"}]");
    }

    JsonNode array;

    try
    {
      array = JsonMapper.builder().build().readTree(json);
    }
    catch (JacksonException e)
    {
      // Don't include the exception message: it can echo the passwords
      throw new IllegalStateException("The [" + source + "] property is not valid JSON");
    }

    if (!array.isArray() || array.isEmpty())
    {
      throw new IllegalStateException("The [" + source + "] property must be a non-empty JSON array of users");
    }

    Map<String, UserDetails> users = new LinkedHashMap<>();

    for (int i = 0; i < array.size(); i++)
    {
      JsonNode node = array.get(i);
      String username = text(node, "username");
      String password = text(node, "password");

      if (username.isEmpty() || password.isEmpty())
      {
        throw new IllegalStateException("User " + i + " in the [" + source + "] property requires a username and password");
      }

      if (users.containsKey(username))
      {
        throw new IllegalStateException("Duplicate user [" + username + "] in the [" + source + "] property");
      }

      users.put(username, user(username, password));
    }

    return users;
  }

  private static UserDetails user(String username, String password)
  {
    if (!password.startsWith("{"))
    {
      password = "{noop}" + password;
    }

    return User.withUsername(username).password(password).roles("USER").build();
  }

  private static String text(JsonNode node, String field)
  {
    JsonNode value = node.isObject() ? node.get(field) : null;

    return value != null && value.isString() ? value.asString().trim() : "";
  }
}
