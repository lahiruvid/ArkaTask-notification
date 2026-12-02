package com.arkatasks.login;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import org.junit.jupiter.api.Test;

class SupabaseSettingsTest {
  static final String URL = "https://abcdefghijklmnopqrst.supabase.co";

  static String jwtWithRole(String role) throws Exception {
    return TestTokens.b64("{\"alg\":\"HS256\"}".getBytes()) + "."
        + TestTokens.b64(TestTokens.JSON.writeValueAsBytes(Map.of("role", role))) + ".sig";
  }

  @Test
  void acceptsThePublicAnonKey() throws Exception {
    assertEquals(URL + "/auth/v1", new SupabaseSettings(URL + "/", jwtWithRole("anon")).issuer());
    assertEquals(URL, new SupabaseSettings(URL, "sb_publishable_abc").url());
  }

  @Test
  void refusesServiceRoleSecretKeysAndOtherHosts() throws Exception {
    String serviceRole = jwtWithRole("service_role");
    assertThrows(IllegalStateException.class, () -> new SupabaseSettings(URL, serviceRole));
    assertThrows(IllegalStateException.class, () -> new SupabaseSettings(URL, "sb_secret_abc"));
    assertThrows(IllegalStateException.class, () -> new SupabaseSettings("", "sb_publishable_abc"));
    assertThrows(IllegalStateException.class, () -> new SupabaseSettings("https://evil.example.com", "sb_publishable_abc"));
  }
}
