package com.arkatasks.app;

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
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** PostgREST RPC client for the functions in supabase/schema.sql. */
public class SupabaseRest implements SupabaseApi {
  private static final Logger log = LoggerFactory.getLogger(SupabaseRest.class);

  private final SupabaseSettings settings;
  private final String baseUrl;
  private final HttpClient http;
  private final ObjectMapper json;
  private final Duration timeout;

  public SupabaseRest(SupabaseSettings settings, HttpClient http, ObjectMapper json, Duration timeout) {
    this(settings, settings.url(), http, json, timeout);
  }

  /** baseUrl differs from settings.url() only in tests (a local fake PostgREST). */
  SupabaseRest(SupabaseSettings settings, String baseUrl, HttpClient http, ObjectMapper json, Duration timeout) {
    this.settings = settings;
    this.baseUrl = baseUrl;
    this.http = http;
    this.json = json;
    this.timeout = timeout;
  }

  public static HttpClient defaultClient() {
    return HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build();
  }

  @Override
  public Optional<Access> myAccess(String userJwt) {
    JsonNode rows = rpc("my_access", json.createObjectNode(), userJwt);
    JsonNode row = rows.isArray() ? rows.path(0) : rows;
    if (row.isMissingNode() || row.isNull() || row.path("email").asText("").isEmpty()) {
      return Optional.empty();
    }
    return Optional.of(new Access(
        row.path("email").asText(),
        row.path("role").asText(),
        row.path("employee_id").isNull() ? null : row.path("employee_id").asText(null)));
  }

  @Override
  public JsonNode employeeHome(String userJwt, LocalDate today, LocalDate tomorrow) {
    ObjectNode args = json.createObjectNode()
        .put("p_today", today.toString())
        .put("p_tomorrow", tomorrow.toString());
    return rpc("employee_home", args, userJwt);
  }

  @Override
  public JsonNode cleanDetails(String userJwt, String apartmentId, LocalDate date) {
    ObjectNode args = json.createObjectNode()
        .put("p_apartment_id", apartmentId)
        .put("p_date", date.toString());
    return rpc("clean_details", args, userJwt);
  }

  @Override
  public String outboxStore(JsonNode details, String cleanTime) {
    ObjectNode args = json.createObjectNode().put("p_token", settings.relayToken());
    args.set("p_row", details);
    args.put("p_clean_time", cleanTime);
    return rpc("outbox_store", args, null).asText("");
  }

  @Override
  public List<OutboxRow> outboxPending(int limit) {
    ObjectNode args = json.createObjectNode()
        .put("p_token", settings.relayToken())
        .put("p_limit", limit);
    List<OutboxRow> rows = new ArrayList<>();
    for (JsonNode row : rpc("outbox_pending", args, null)) {
      rows.add(new OutboxRow(
          row.path("apartment_id").asText(),
          LocalDate.parse(row.path("date").asText()),
          row.path("employee_id").asText(),
          row.path("employee_name").asText(""),
          row.path("employee_phone").isNull() ? null : row.path("employee_phone").asText(null),
          row.path("apartment_name").asText(""),
          row.path("clean_time").isNull() ? null : row.path("clean_time").asText(null),
          row.path("created_at").asText("")));
    }
    return rows;
  }

  @Override
  public boolean outboxMarkRelayed(OutboxRow row) {
    ObjectNode args = json.createObjectNode()
        .put("p_token", settings.relayToken())
        .put("p_apartment_id", row.apartmentId())
        .put("p_date", row.date().toString())
        .put("p_employee_id", row.employeeId());
    return rpc("outbox_mark_relayed", args, null).asBoolean(false);
  }

  /**
   * POST /rest/v1/rpc/{name}. With a user JWT Supabase runs the function as that user;
   * without one it runs as anon (only the token-checked outbox functions allow that).
   */
  JsonNode rpc(String name, ObjectNode args, String userJwt) {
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
    // PostgREST: 401 for a bad or expired JWT, 403/42501 when a function refuses.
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
