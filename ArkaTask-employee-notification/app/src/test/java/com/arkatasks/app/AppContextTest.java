package com.arkatasks.app;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;

/** The whole app starts with fake Supabase values, health is public and /api/* needs a JWT. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "arkatasks.supabase.url=https://abcdefghijklmnopqrst.supabase.co",
    "arkatasks.supabase.anon-key=sb_publishable_test",
    "arkatasks.outbox.relay-token=rrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrr",
    "arkatasks.outbox.initial-delay-ms=3600000"
})
class AppContextTest {
  @Autowired
  TestRestTemplate http;

  @Test
  void healthIsUp() {
    assertEquals(200, http.getForEntity("/actuator/health/liveness", String.class).getStatusCode().value());
  }

  @Test
  void apiNeedsAJwt() {
    ResponseEntity<String> login = http.postForEntity("/api/login", null, String.class);
    // 401 without a token, or 503 while the (unreachable) test JWKS is not loaded.
    int status = login.getStatusCode().value();
    assertEquals(true, status == 401 || status == 503, "status " + status);
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth("not.a.jwt");
    ResponseEntity<String> clean = http.exchange("/api/cleans", HttpMethod.POST,
        new HttpEntity<>("{\"apartmentId\":\"p1\",\"date\":\"2026-12-02\"}", headers), String.class);
    assertEquals(true, clean.getStatusCode().value() == 401 || clean.getStatusCode().value() == 503);
  }

  @Test
  void otherPathsAreNotExposed() {
    assertEquals(404, http.getForEntity("/actuator/env", String.class).getStatusCode().value());
  }
}
