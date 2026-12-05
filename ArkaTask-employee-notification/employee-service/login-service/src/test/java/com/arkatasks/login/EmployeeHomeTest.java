package com.arkatasks.login;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** EmployeeHome against a tiny local fake of PostgREST. */
class EmployeeHomeTest {
  final Map<String, String> replies = new ConcurrentHashMap<>();
  final List<String> bodies = new ArrayList<>();
  final List<String> auth = new ArrayList<>();
  final HttpServer server;
  final EmployeeHome home;

  EmployeeHomeTest() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", exchange -> {
      synchronized (bodies) {
        bodies.add(exchange.getRequestURI().getPath() + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        auth.add(exchange.getRequestHeaders().getFirst("Authorization"));
      }
      byte[] reply = replies.getOrDefault(exchange.getRequestURI().getPath(), "null").getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(200, reply.length);
      exchange.getResponseBody().write(reply);
      exchange.close();
    });
    server.start();
    SupabaseSettings settings = new SupabaseSettings("https://abcdefghijklmnopqrst.supabase.co", "sb_publishable_x");
    SupabaseRpc rpc = new SupabaseRpc(settings, "http://127.0.0.1:" + server.getAddress().getPort(),
        SupabaseRpc.defaultClient(), TestTokens.JSON, Duration.ofSeconds(5));
    // 23:30 UTC on 1 December is already 2 December in Rome.
    Clock clock = Clock.fixed(Instant.parse("2026-12-01T23:30:00Z"), ZoneOffset.UTC);
    home = new EmployeeHome(rpc, clock, ZoneId.of("Europe/Rome"));
  }

  @AfterEach
  void stop() {
    server.stop(0);
  }

  static JwtVerifier.VerifiedJwt jwt() {
    return new JwtVerifier.VerifiedJwt("user.jwt.token", "u1", "maria@gmail.com");
  }

  @Test
  void employeeGetsTheirHomeWithRomeDatesAndTheirOwnJwt() {
    replies.put("/rest/v1/rpc/my_access", "[{\"email\":\"maria@gmail.com\",\"role\":\"employee\",\"employee_id\":\"e1\"}]");
    replies.put("/rest/v1/rpc/employee_home", "{\"employeeId\":\"e1\",\"name\":\"Maria\",\"today\":[]}");
    JsonNode result = home.load(jwt());
    assertEquals("Maria", result.path("name").asText());
    assertEquals(true, bodies.get(1).contains("\"p_today\":\"2026-12-02\""));
    assertEquals("Bearer user.jwt.token", auth.get(1));
  }

  @Test
  void notOnTheAllowlistIs403() {
    replies.put("/rest/v1/rpc/my_access", "[]");
    assertEquals(403, assertThrows(ApiException.class, () -> home.load(jwt())).status());
  }

  @Test
  void adminsUseTheOwnerApp() {
    replies.put("/rest/v1/rpc/my_access", "[{\"email\":\"lahiruvid@gmail.com\",\"role\":\"admin\",\"employee_id\":null}]");
    assertEquals(403, assertThrows(ApiException.class, () -> home.load(jwt())).status());
  }

  @Test
  void archivedEmployeeIs403() {
    replies.put("/rest/v1/rpc/my_access", "[{\"email\":\"maria@gmail.com\",\"role\":\"employee\",\"employee_id\":\"e1\"}]");
    replies.put("/rest/v1/rpc/employee_home", "null");
    assertEquals(403, assertThrows(ApiException.class, () -> home.load(jwt())).status());
  }
}
