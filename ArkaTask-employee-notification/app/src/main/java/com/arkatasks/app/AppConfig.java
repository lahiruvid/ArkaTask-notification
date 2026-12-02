package com.arkatasks.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Wires the plain-Java pieces. Every value comes from environment variables (see .env.example). */
@Configuration(proxyBeanMethods = false)
public class AppConfig {

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  SupabaseSettings supabaseSettings(
      @Value("${arkatasks.supabase.url:}") String url,
      @Value("${arkatasks.supabase.anon-key:}") String anonKey,
      @Value("${arkatasks.outbox.relay-token:}") String relayToken) {
    // Throws at startup when a value is missing or is a secret key: fail fast, never half-run.
    return new SupabaseSettings(url, anonKey, relayToken);
  }

  @Bean(destroyMethod = "close")
  JwksCache jwksCache(SupabaseSettings settings, ObjectMapper json, Clock clock) {
    JwksCache cache = new JwksCache(settings.jwksUri(), JwksCache.httpsFetcher(), json,
        Duration.ofSeconds(60), clock);
    cache.start(Duration.ofSeconds(30), Duration.ofHours(12));
    return cache;
  }

  @Bean
  JwtVerifier jwtVerifier(JwksCache jwks, SupabaseSettings settings, Clock clock, ObjectMapper json) {
    return new JwtVerifier(jwks, settings.issuer(), "authenticated", 30, clock, json);
  }

  @Bean
  SupabaseApi supabaseApi(SupabaseSettings settings, ObjectMapper json) {
    return new SupabaseRest(settings, SupabaseRest.defaultClient(), json, Duration.ofSeconds(10));
  }

  @Bean
  NotificationFeed notificationFeed() {
    return new NotificationFeed(100);
  }

  @Bean
  EmployeeService employeeService(SupabaseApi supabase, Clock clock, NotificationFeed feed,
      @Value("${arkatasks.timezone:Europe/Rome}") String timezone) {
    return new EmployeeService(supabase, clock, ZoneId.of(timezone), feed);
  }

  @Bean
  OutboxRelay outboxRelay(SupabaseApi supabase, NotificationFeed feed,
      @Value("${arkatasks.outbox.batch:20}") int batch) {
    return new OutboxRelay(supabase, feed, batch);
  }

  /** JWT check on every /api/* call, before any controller runs. */
  @Bean
  FilterRegistrationBean<JwtFilter> jwtFilter(JwtVerifier verifier, ObjectMapper json) {
    FilterRegistrationBean<JwtFilter> registration = new FilterRegistrationBean<>(new JwtFilter(verifier, json));
    registration.addUrlPatterns("/api/*");
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
    return registration;
  }
}
