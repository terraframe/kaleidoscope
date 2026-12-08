/*
 * Copyright (c) 2025 TerraFrame
 *
 * Licensed under the MIT License. See the LICENSE file in the project root
 * for full license information.
 */
package net.geoprism.geoai.explorer.web.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.security.core.userdetails.UserDetails;

public class UsersSecurityConfigTest
{
  @Test
  public void testReadUsers()
  {
    Map<String, UserDetails> users = UsersSecurityConfig.readUsers("[{\"username\":\"admin\",\"password\":\" secret \"},{\"username\":\"carol\",\"password\":\"{bcrypt}$2a$10$abc\"}]");

    assertEquals(2, users.size());
    assertEquals("{noop}secret", users.get("admin").getPassword());
    assertEquals("{bcrypt}$2a$10$abc", users.get("carol").getPassword());
  }

  @Test
  public void testInvalidUsers()
  {
    assertThrows(IllegalStateException.class, () -> UsersSecurityConfig.readUsers(null));
    assertThrows(IllegalStateException.class, () -> UsersSecurityConfig.readUsers(" "));
    assertThrows(IllegalStateException.class, () -> UsersSecurityConfig.readUsers("not json"));
    assertThrows(IllegalStateException.class, () -> UsersSecurityConfig.readUsers("[]"));
    assertThrows(IllegalStateException.class, () -> UsersSecurityConfig.readUsers("{\"username\":\"admin\",\"password\":\"a\"}"));
    assertThrows(IllegalStateException.class, () -> UsersSecurityConfig.readUsers("[{\"username\":\"admin\"}]"));
    assertThrows(IllegalStateException.class, () -> UsersSecurityConfig.readUsers("[{\"username\":\"admin\",\"password\":1}]"));
    assertThrows(IllegalStateException.class, () -> UsersSecurityConfig.readUsers("[{\"username\":\"admin\",\"password\":\"a\"},{\"username\":\"admin\",\"password\":\"b\"}]"));
  }

  @Test
  public void testUsersPropertyTakesPrecedence()
  {
    Map<String, UserDetails> users = UsersSecurityConfig.resolveUsers("[{\"username\":\"admin\",\"password\":\"secret\"}]", "legacy", "legacy-password");

    assertEquals(1, users.size());
    assertEquals("{noop}secret", users.get("admin").getPassword());
  }

  @Test
  public void testJsonInLegacyUsername()
  {
    // The CWBI hack: SPRING_SECURITY_USER_NAME holds the JSON array, and
    // SPRING_SECURITY_USER_PASSWORD is ignored.
    Map<String, UserDetails> users = UsersSecurityConfig.resolveUsers("", " [{\"username\":\"admin\",\"password\":\"secret\"},{\"username\":\"gki_demo\",\"password\":\"demo\"}] ", "ignored");

    assertEquals(2, users.size());
    assertEquals("{noop}secret", users.get("admin").getPassword());
    assertEquals("{noop}demo", users.get("gki_demo").getPassword());
  }

  @Test
  public void testLegacySingleUser()
  {
    Map<String, UserDetails> users = UsersSecurityConfig.resolveUsers(null, "admin", "secret");

    assertEquals(1, users.size());
    assertEquals("{noop}secret", users.get("admin").getPassword());
  }

  @Test
  public void testNoUsersConfigured()
  {
    assertThrows(IllegalStateException.class, () -> UsersSecurityConfig.resolveUsers(null, null, null));
    assertThrows(IllegalStateException.class, () -> UsersSecurityConfig.resolveUsers(" ", " ", " "));
    // A username without a password
    assertThrows(IllegalStateException.class, () -> UsersSecurityConfig.resolveUsers(null, "admin", ""));
    // Invalid JSON in the legacy username
    assertThrows(IllegalStateException.class, () -> UsersSecurityConfig.resolveUsers(null, "[{not json", "x"));
  }
}
