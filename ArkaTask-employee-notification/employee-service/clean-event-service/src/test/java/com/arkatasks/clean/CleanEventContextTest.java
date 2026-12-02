package com.arkatasks.clean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;

/** Starts without Kafka/RabbitMQ brokers (listeners off); /api/cleans needs a JWT. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "supabase.url=https://abcdefghijklmnopqrst.supabase.co",
    "supabase.anon-key=sb_publishable_test",
    "app.outbox.relay-token=rrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrrr",
    "app.outbox.relay-initial-delay-ms=3600000",
    "spring.kafka.listener.auto-startup=false",
    "spring.rabbitmq.listener.simple.auto-startup=false",
    "spring.kafka.admin.fail-fast=false",
    "spring.kafka.admin.auto-create=false",
    "eureka.client.enabled=false",
    "management.tracing.enabled=false",
    "management.health.rabbit.enabled=false"
})
class CleanEventContextTest {
  @Autowired
  TestRestTemplate http;

  @Test
  void healthIsUp() {
    assertEquals(200, http.getForEntity("/actuator/health", String.class).getStatusCode().value());
  }

  @Test
  void cleansWithoutJwtAreRefused() {
    int status = http.postForEntity("/api/cleans", null, String.class).getStatusCode().value();
    assertTrue(status == 401 || status == 503, "status " + status);
  }
}
