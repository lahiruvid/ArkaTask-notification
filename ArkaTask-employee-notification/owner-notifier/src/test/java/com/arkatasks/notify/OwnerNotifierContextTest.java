package com.arkatasks.notify;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;

/** Starts without RabbitMQ (listener off); the notifications API needs a JWT. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "supabase.url=https://abcdefghijklmnopqrst.supabase.co",
    "supabase.anon-key=sb_publishable_test",
    "spring.rabbitmq.listener.simple.auto-startup=false",
    "eureka.client.enabled=false",
    "management.tracing.enabled=false",
    "management.health.rabbit.enabled=false"
})
class OwnerNotifierContextTest {
  @Autowired
  TestRestTemplate http;

  @Test
  void healthIsUp() {
    assertEquals(200, http.getForEntity("/actuator/health", String.class).getStatusCode().value());
  }

  @Test
  void notificationsNeedAJwt() {
    int status = http.getForEntity("/api/notifications/latest", String.class).getStatusCode().value();
    assertTrue(status == 401 || status == 503, "status " + status);
  }
}
