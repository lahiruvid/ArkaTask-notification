package com.arkatasks.notify;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

/** The RabbitMQ queue, Supabase settings, and the JWT filter on /api/*. */
@Configuration(proxyBeanMethods = false)
public class NotifierConfig {
  static final String QUEUE = "owner-notifications";

  @Bean
  Queue ownerNotifications() {
    return new Queue(QUEUE, true);
  }

  @Bean
  OwnerNotifier ownerNotifier(ObjectMapper json) {
    return new OwnerNotifier(json, 100);
  }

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
  FilterRegistrationBean<JwtFilter> jwtFilter(JwtVerifier verifier, ObjectMapper json) {
    FilterRegistrationBean<JwtFilter> registration = new FilterRegistrationBean<>(new JwtFilter(verifier, json));
    registration.addUrlPatterns("/api/*");
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
    return registration;
  }

  /** Listens on the queue the clean-event-service outbox relay publishes to. */
  @Component
  static class Listener {
    private final OwnerNotifier notifier;

    Listener(OwnerNotifier notifier) {
      this.notifier = notifier;
    }

    @RabbitListener(queues = QUEUE)
    public void onClean(String body) throws Exception {
      notifier.onClean(body);
    }
  }
}
