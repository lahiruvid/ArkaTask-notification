package com.arkatasks.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * ArkaTasks Lite: one Spring Boot app (modular monolith) for employee login, clean taps and
 * the owner notification relay. Supabase is the only database; the outbox table replaces
 * Kafka and RabbitMQ.
 */
@SpringBootApplication
@EnableScheduling
public class ArkaTasksApplication {
  public static void main(String[] args) {
    SpringApplication.run(ArkaTasksApplication.class, args);
  }
}
