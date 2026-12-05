package com.arkatasks.login;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/** Supabase settings from the environment, the JWKS cache and the JWT filter on /api/*. */
@Configuration(proxyBeanMethods = false)
public class LoginConfig {

  @Bean
  Clock clock() {
    return Clock.systemUTC();
  }

  @Bean
  SupabaseSettings supabaseSettings(
      @Value("${supabase.url:}") String url, @Value("${supabase.anon-key:}") String anonKey) {
    // Fails fast at startup when missing, or when a service_role / sb_secret_ key is given.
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
  EmployeeHome employeeHome(SupabaseRpc supabase, Clock clock, @Value("${app.timezone:Europe/Rome}") String zone) {
    return new EmployeeHome(supabase, clock, ZoneId.of(zone));
  }

  @Bean
  FilterRegistrationBean<JwtFilter> jwtFilter(JwtVerifier verifier, ObjectMapper json) {
    FilterRegistrationBean<JwtFilter> registration = new FilterRegistrationBean<>(new JwtFilter(verifier, json));
    registration.addUrlPatterns("/api/*");
    registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
    return registration;
  }
}
