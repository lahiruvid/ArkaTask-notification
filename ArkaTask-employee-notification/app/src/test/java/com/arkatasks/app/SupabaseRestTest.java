package com.arkatasks.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Talks to a tiny local fake of PostgREST to check URLs, headers and bodies. */
class SupabaseRestTest {
  record Seen(String path, String apikey, String authorization, String body) {}

  final List<Seen> seen = new ArrayList<>();
  final Map<String, String> replies = new ConcurrentHashMap<>();
  final Map<String, Integer> statuses = new ConcurrentHashMap<>();
  final HttpServer server;
  final SupabaseRest rest;

  SupabaseRestTest() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", exchange -> {
      String path = exchange.getRequestURI().getPath();
      String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
      synchronized (seen) {
        seen.add(new Seen(path, exchange.getRequestHeaders().getFirst("apikey"),
            exchange.getRequestHeaders().getFirst("Authorization"), body));
      }
      byte[] reply = replies.getOrDefault(path, "null").getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(statuses.getOrDefault(path, 200), reply.length);
      exchange.getResponseBody().write(reply);
      exchange.close();
    });
    server.start();
    SupabaseSettings settings = new SupabaseSettings("https://abcdefghijklmnopqrst.supabase.co",
        "sb_publishable_test", "r".repeat(40));
    rest = new SupabaseRest(settings, "http://127.0.0.1:" + server.getAddress().getPort(),
        SupabaseRest.defaultClient(), TestTokens.JSON, Duration.ofSeconds(5));
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  @Test
  void userCallsCarryTheEmployeesJwt() {
    replies.put("/rest/v1/rpc/my_access", "[{\"email\":\"maria@gmail.com\",\"role\":\"employee\",\"employee_id\":\"e1\"}]");
    SupabaseApi.Access access = rest.myAccess("user.jwt.here").orElseThrow();
    assertEquals("e1", access.employeeId());
    assertFalse(access.admin());
    Seen call = seen.get(0);
    assertEquals("sb_publishable_test", call.apikey());
    assertEquals("Bearer user.jwt.here", call.authorization());
  }

  @Test
  void noRowMeansNoAccess() {
    replies.put("/rest/v1/rpc/my_access", "[]");
    assertTrue(rest.myAccess("user.jwt.here").isEmpty());
  }

  @Test
  void homeSendsTheDates() throws Exception {
    replies.put("/rest/v1/rpc/employee_home", "{\"employeeId\":\"e1\"}");
    JsonNode home = rest.employeeHome("u.j.t", LocalDate.parse("2026-12-02"), LocalDate.parse("2026-12-03"));
    assertEquals("e1", home.path("employeeId").asText());
    JsonNode body = TestTokens.JSON.readTree(seen.get(0).body());
    assertEquals("2026-12-02", body.path("p_today").asText());
    assertEquals("2026-12-03", body.path("p_tomorrow").asText());
  }

  @Test
  void relayCallsUseTheTokenAndNoUserJwt() throws Exception {
    replies.put("/rest/v1/rpc/outbox_pending",
        "[{\"apartment_id\":\"p1\",\"date\":\"2026-12-02\",\"employee_id\":\"e1\",\"employee_name\":\"Maria\","
            + "\"employee_phone\":null,\"apartment_name\":\"Via Roma\",\"clean_time\":\"10:00\",\"created_at\":\"x\"}]");
    replies.put("/rest/v1/rpc/outbox_mark_relayed", "true");
    List<SupabaseApi.OutboxRow> rows = rest.outboxPending(5);
    assertEquals(1, rows.size());
    assertNull(rows.get(0).employeePhone());
    assertTrue(rest.outboxMarkRelayed(rows.get(0)));
    Seen pending = seen.get(0);
    assertNull(pending.authorization(), "publishable keys are not sent as a bearer token");
    assertEquals("r".repeat(40), TestTokens.JSON.readTree(pending.body()).path("p_token").asText());
  }

  @Test
  void expiredUserJwtIs401AndRefusalIs403() {
    statuses.put("/rest/v1/rpc/clean_details", 401);
    assertEquals(401, assertThrows(ApiException.class,
        () -> rest.cleanDetails("u.j.t", "p1", LocalDate.parse("2026-12-02"))).status());
    statuses.put("/rest/v1/rpc/clean_details", 403);
    assertEquals(403, assertThrows(ApiException.class,
        () -> rest.cleanDetails("u.j.t", "p1", LocalDate.parse("2026-12-02"))).status());
    statuses.put("/rest/v1/rpc/outbox_store", 500);
    assertEquals(503, assertThrows(ApiException.class,
        () -> rest.outboxStore(TestTokens.JSON.createObjectNode(), "10:00")).status());
  }

  @Test
  void unreachableDatabaseIs503() {
    server.stop(0);
    assertEquals(503, assertThrows(ApiException.class, () -> rest.myAccess("u.j.t")).status());
  }
}
