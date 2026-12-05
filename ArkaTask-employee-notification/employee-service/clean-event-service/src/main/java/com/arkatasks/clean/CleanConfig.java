package com.arkatasks.clean;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.kafka.core.KafkaTemplate;

/** Supabase settings and relay token from the environment, JWT filter on /api/*, Kafka publisher. */
@Configuration(proxyBeanMethods = false)
public class CleanConfig {
  private static final Logger log = LoggerFactory.getLogger(CleanConfig.class);

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  SupabaseSettings supabaseSettings(
      @Value("${supabase.url:}") String url, @Value("${supabase.anon-key:}") String anonKey) {
    return new SupabaseSettings(url, anonKey);
  }

  @Bean(destroyMethod = "close")
  JwksCache jwksCache(SupabaseSettings settings, ObjectMapper json, Clock clock) {
    JwksCache cache = new JwksCache(settings.jwksUri(), JwksCache.httpsFetcher(), json, Duration.ofSeconds(60), clock);
    cache.start(Duration.ofSeconds(30), Duration.ofHours(12));
    return cache;
  }

  @Bean
  JwtVerifier jwtVerifier(JwksCache jwks, SupabaseSettings settings, Clock clock, ObjectMapper json) {
    return new JwtVerifier(jwks, settings.issuer(), "authenticated", 30, clock, json);
  }

  @Bean
  SupabaseRpc supabaseRpc(SupabaseSettings settings, ObjectMapper json) {
    return new SupabaseRpc(settings, json);
  }

  @Bean
  CleanTaps.Publisher kafkaPublisher(KafkaTemplate<String, String> kafka) {
    return (key, value) -> {
      try {
        kafka.send(MessagingConfig.TOPIC, key, value).get(10, TimeUnit.SECONDS);
      } catch (InterruptedException ex) {
        Thread.currentThread().interrupt();
        throw ApiException.unavailable("Could not record the clean. Try again.");
      } catch (ExecutionException | TimeoutException | RuntimeException ex) {
        log.error("Kafka did not accept the clean event: {}", ex.getClass().getSimpleName());
        throw ApiException.unavailable("Could not record the clean. Try again.");
      }
    };
  }

  @Bean
  CleanTaps cleanTaps(SupabaseRpc supabase, CleanTaps.Publisher publisher, Clock clock,
      @Value("${app.timezone:Europe/Rome}") String zone) {
    return new CleanTaps(supabase, publisher, clock, ZoneId.of(zone));
  }

  @Bean
  Outbox outbox(SupabaseRpc supabase, ObjectMapper json,
      @Value("${app.outbox.relay-token:}") String relayToken,
      @Value("${app.outbox.batch-size:20}") int batchSize) {
    // Fails fast at startup without a 32+ character OUTBOX_RELAY_TOKEN.
    return new Outbox(supabase, SupabaseSettings.requireRelayToken(relayToken), json, batchSize);
  }

  @Bean
  FilterRegistrationBean<JwtFilter> jwtFilter(JwtVerifier verifier, ObjectMapper json) {
    FilterRegistrationBean<JwtFilter> registration = new FilterRegistrationBean<>(new JwtFilter(verifier, json));
    registration.addUrlPatterns("/api/*");
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
    return registration;
  }
}
