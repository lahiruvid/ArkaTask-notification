package com.arkatasks.login;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;

/** The service starts with fake Supabase values; /api/login needs a JWT; health is up. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "supabase.url=https://abcdefghijklmnopqrst.supabase.co",
    "supabase.anon-key=sb_publishable_test",
    "eureka.client.enabled=false",
    "management.tracing.enabled=false"
})
class LoginContextTest {
  @Autowired
  TestRestTemplate http;

  @Test
  void healthIsUp() {
    assertEquals(200, http.getForEntity("/actuator/health", String.class).getStatusCode().value());
  }

  @Test
  void loginWithoutJwtIsRefused() {
    int status = http.postForEntity("/api/login", null, String.class).getStatusCode().value();
    assertTrue(status == 401 || status == 503, "status " + status);
  }
}
