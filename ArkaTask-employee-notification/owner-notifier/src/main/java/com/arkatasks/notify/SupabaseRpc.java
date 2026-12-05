package com.arkatasks.notify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * PostgREST RPC client for the functions in supabase/schema.sql. User calls carry the user's
 * own JWT so Supabase applies the allowlist and RLS; relay calls carry no user (the relay token
 * inside the arguments is their key). The service_role key is never used.
 */
public class SupabaseRpc {
  /** One row of public.access_allowlist for the signed-in Google email. */
  public record Access(String email, String role, String employeeId) {
    public boolean admin() {
      return "admin".equals(role);
    }
  }

  private static final Logger log = LoggerFactory.getLogger(SupabaseRpc.class);

  private final SupabaseSettings settings;
  private final String baseUrl;
  private final HttpClient http;
  private final ObjectMapper json;
  private final Duration timeout;

  public SupabaseRpc(SupabaseSettings settings, ObjectMapper json) {
    this(settings, settings.url(), defaultClient(), json, Duration.ofSeconds(10));
  }

  /** baseUrl differs from settings.url() only in tests (a local fake PostgREST). */
  SupabaseRpc(SupabaseSettings settings, String baseUrl, HttpClient http, ObjectMapper json, Duration timeout) {
    this.settings = settings;
    this.baseUrl = baseUrl;
    this.http = http;
    this.json = json;
    this.timeout = timeout;
  }

  static HttpClient defaultClient() {
    return HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build();
  }

  public ObjectNode args() {
    return json.createObjectNode();
  }

  /** The caller's allowlist row, or empty when the Google email is not on the list. */
  public Optional<Access> myAccess(String userJwt) {
    JsonNode rows = call("my_access", args(), userJwt);
    JsonNode row = rows.isArray() ? rows.path(0) : rows;
    if (row.isMissingNode() || row.isNull() || row.path("email").asText("").isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(new Access(
        row.path("email").asText(),
        row.path("role").asText(),
        row.path("employee_id").isNull() ? null : row.path("employee_id").asText(null)));
  }

  /** POST /rest/v1/rpc/{name}. userJwt null = anon (token-checked outbox functions only). */
  public JsonNode call(String name, ObjectNode args, String userJwt) {
    HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + "/rest/v1/rpc/" + name))
        .timeout(timeout)
        .header("apikey", settings.anonKey())
        .header("Content-Type", "application/json")
        .header("Accept", "application/json");
    if (userJwt != null) {
      request.header("Authorization", "Bearer " + userJwt);
    } else if (settings.anonKeyIsJwt()) {
      request.header("Authorization", "Bearer " + settings.anonKey());
    }
    HttpResponse<String> response;
    try {
      response = http.send(
          request.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(args))).build(),
          HttpResponse.BodyHandlers.ofString());
    } catch (InterruptedException ex) {
      Thread.currentThread().interrupt();
      throw ApiException.unavailable("The database did not answer. Try again.");
    } catch (IOException ex) {
      log.warn("Supabase rpc {} failed: {}", name, ex.getMessage());
      throw ApiException.unavailable("The database did not answer. Try again.");
    }
    int status = response.statusCode();
    if (status == 200) {
      try {
        String body = response.body();
        return body == null || body.isBlank() ? NullNode.getInstance() : json.readTree(body);
      } catch (IOException ex) {
        throw ApiException.unavailable("The database sent an unreadable answer.");
      }
    }
    if (status == 204) return NullNode.getInstance();
    log.warn("Supabase rpc {} answered HTTP {}", name, status);
    if (userJwt != null && status == 401) throw ApiException.unauthorized();
    if (status == 401 || status == 403) {
      throw userJwt != null
          ? ApiException.forbidden("This Google account may not do that.")
          : ApiException.unavailable("The outbox relay token was refused by Supabase.");
    }
    throw ApiException.unavailable("The database answered HTTP " + status + ". Try again.");
  }
}
