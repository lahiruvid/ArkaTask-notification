package com.arkatasks.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Server-side Supabase values, all from environment variables (GitHub Secrets -> .env on the VM).
 * Only the project URL and the PUBLIC anon key are allowed here: a service_role or sb_secret_
 * key stops the app at startup. The relay token is our own secret for the outbox functions.
 */
public record SupabaseSettings(String url, String anonKey, String relayToken) {
  private static final Pattern PROJECT_HOST = Pattern.compile("^[a-z0-9]{20}\\.supabase\\.co$");

  public SupabaseSettings {
    url = requireProjectUrl(url);
    anonKey = requirePublicKey(anonKey);
    relayToken = requireRelayToken(relayToken);
  }

  /** https://&lt;project-ref&gt;.supabase.co/auth/v1 */
  public String issuer() {
    return url + "/auth/v1";
  }

  public URI jwksUri() {
    return URI.create(issuer() + "/.well-known/jwks.json");
  }

  /** True for legacy JWT anon keys, which may also go in the Authorization header. */
  public boolean anonKeyIsJwt() {
    return anonKey.chars().filter(c -> c == '.').count() == 2;
  }

  static String requireProjectUrl(String raw) {
    String value = raw == null ? "" : raw.trim().replaceAll("/+$", "");
    if (value.isEmpty()) {
      throw new IllegalStateException("SUPABASE_URL is not set.");
    }
    URI uri;
    try {
      uri = URI.create(value);
    } catch (IllegalArgumentException ex) {
      throw new IllegalStateException("SUPABASE_URL is not a valid URL.");
    }
    String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
    if (!"https".equals(uri.getScheme()) || !PROJECT_HOST.matcher(host).matches()
        || uri.getPort() != -1 || (uri.getPath() != null && !uri.getPath().isEmpty())
        || uri.getQuery() != null || uri.getUserInfo() != null) {
      throw new IllegalStateException(
          "SUPABASE_URL must look like https://<20-character-ref>.supabase.co");
    }
    return "https://" + host;
  }

  static String requirePublicKey(String raw) {
    String key = raw == null ? "" : raw.replaceAll("\\s+", "");
    if (key.isEmpty()) {
      throw new IllegalStateException("SUPABASE_ANON_KEY is not set.");
    }
    if (key.startsWith("sb_secret_")) {
      throw new IllegalStateException(
          "SUPABASE_ANON_KEY is a secret key. Use the public anon or sb_publishable_ key.");
    }
    if (key.startsWith("sb_publishable_")) {
      return key;
    }
    String[] parts = key.split("\\.");
    if (parts.length != 3) {
      throw new IllegalStateException("SUPABASE_ANON_KEY is not a Supabase anon key.");
    }
    String role;
    try {
      JsonNode payload = new ObjectMapper().readTree(
          new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
      role = payload.path("role").asText("");
    } catch (Exception ex) {
      throw new IllegalStateException("SUPABASE_ANON_KEY is not a Supabase anon key.");
    }
    if (!"anon".equals(role)) {
      throw new IllegalStateException(
          "SUPABASE_ANON_KEY has role '" + role + "'. Only the public anon key may be on the server.");
    }
    return key;
  }

  static String requireRelayToken(String raw) {
    String token = raw == null ? "" : raw.trim();
    if (token.length() < 32) {
      throw new IllegalStateException(
          "OUTBOX_RELAY_TOKEN must be set to a random value of at least 32 characters.");
    }
    return token;
  }

  @Override
  public String toString() {
    return "SupabaseSettings[url=" + url + ", anonKey=<public>, relayToken=<hidden>]";
  }
}
