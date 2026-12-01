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
}
