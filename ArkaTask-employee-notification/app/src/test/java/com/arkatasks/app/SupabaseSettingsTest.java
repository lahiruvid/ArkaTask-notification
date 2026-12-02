package com.arkatasks.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.Test;

class SupabaseSettingsTest {
  static final String URL = "https://abcdefghijklmnopqrst.supabase.co";
  static final String TOKEN = "r".repeat(40);

  static String jwtWithRole(String role) throws Exception {
    return TestTokens.b64("{\"alg\":\"HS256\"}".getBytes()) + "."
        + TestTokens.b64(TestTokens.JSON.writeValueAsBytes(Map.of("role", role))) + ".sig";
  }

  @Test
  void acceptsPublicKeys() throws Exception {
    SupabaseSettings legacy = new SupabaseSettings(URL + "/", jwtWithRole("anon"), TOKEN);
    assertEquals(URL, legacy.url());
    assertTrue(legacy.anonKeyIsJwt());
    assertEquals(URL + "/auth/v1", legacy.issuer());
    SupabaseSettings publishable = new SupabaseSettings(URL, "sb_publishable_abc123", TOKEN);
    assertFalse(publishable.anonKeyIsJwt());
  }

  @Test
  void refusesServiceRoleAndSecretKeys() throws Exception {
    String serviceRole = jwtWithRole("service_role");
    assertThrows(IllegalStateException.class, () -> new SupabaseSettings(URL, serviceRole, TOKEN));
    assertThrows(IllegalStateException.class, () -> new SupabaseSettings(URL, "sb_secret_abc", TOKEN));
    assertThrows(IllegalStateException.class, () -> new SupabaseSettings(URL, "", TOKEN));
    assertThrows(IllegalStateException.class, () -> new SupabaseSettings(URL, "not-a-key", TOKEN));
  }

  @Test
  void refusesOtherUrls() throws Exception {
    String key = jwtWithRole("anon");
    for (String url : new String[] {"", "http://abcdefghijklmnopqrst.supabase.co",
        "https://evil.example.com", "https://abcdefghijklmnopqrst.supabase.co/rest/v1",
        "https://abcdefghijklmnopqrst.supabase.co:8443", "https://short.supabase.co"}) {
      assertThrows(IllegalStateException.class, () -> new SupabaseSettings(url, key, TOKEN), url);
    }
  }

  @Test
  void refusesShortRelayToken() throws Exception {
    String key = jwtWithRole("anon");
    assertThrows(IllegalStateException.class, () -> new SupabaseSettings(URL, key, "short"));
    assertThrows(IllegalStateException.class, () -> new SupabaseSettings(URL, key, null));
  }

  @Test
  void toStringHidesSecrets() throws Exception {
    String text = new SupabaseSettings(URL, jwtWithRole("anon"), TOKEN).toString();
    assertFalse(text.contains(TOKEN));
  }
}
