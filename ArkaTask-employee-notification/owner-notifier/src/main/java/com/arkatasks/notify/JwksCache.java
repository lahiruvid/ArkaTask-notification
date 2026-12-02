package com.arkatasks.notify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Supabase Auth signing keys from https://&lt;ref&gt;.supabase.co/auth/v1/.well-known/jwks.json,
 * cached in memory. An unknown kid triggers at most one refetch per minRefresh (key rotation).
 * A background thread retries while the keys are missing and re-reads them every maxAge.
 */
public class JwksCache implements AutoCloseable {
  /** One asymmetric verification key. */
  public record Key(String kid, String kty, String alg, PublicKey publicKey) {}

  /** Fetches the raw JWKS JSON. Swappable in tests. */
  public interface Fetcher {
    String fetch(URI uri) throws Exception;
  }

  private static final Logger log = LoggerFactory.getLogger(JwksCache.class);

  private final URI uri;
  private final Fetcher fetcher;
  private final ObjectMapper json;
  private final Duration minRefresh;
  private final Clock clock;
  private volatile Map<String, Key> keys = Map.of();
  private volatile Instant lastAttempt = Instant.EPOCH;
  private volatile Instant lastSuccess = Instant.EPOCH;
  private volatile ScheduledExecutorService background;

  public JwksCache(URI uri, Fetcher fetcher, ObjectMapper json, Duration minRefresh, Clock clock) {
    this.uri = uri;
    this.fetcher = fetcher;
    this.json = json;
    this.minRefresh = minRefresh;
    this.clock = clock;
  }

  /** HTTPS only, short timeouts, no redirects. */
  public static Fetcher httpsFetcher() {
    HttpClient client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build();
    return target -> {
      if (!"https".equalsIgnoreCase(target.getScheme())) {
        throw new IllegalStateException("JWKS URL must use https.");
      }
      HttpResponse<String> res = client.send(
          HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(10)).GET().build(),
          HttpResponse.BodyHandlers.ofString());
      if (res.statusCode() != 200) {
        throw new IllegalStateException("JWKS returned HTTP " + res.statusCode());
      }
      return res.body();
    };
  }

  /** First load, then background retry/refresh. Never throws: token checks answer 503 until loaded. */
  public void start(Duration retryEvery, Duration maxAge) {
    if (!refresh(true)) {
      log.error("Supabase JWKS not loaded from {}. API calls answer 503 until it loads; retrying every {}s.",
          uri, retryEvery.toSeconds());
    }
    ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
      Thread t = new Thread(r, "jwks-refresh");
      t.setDaemon(true);
      return t;
    });
    executor.scheduleWithFixedDelay(() -> {
      try {
        if (!isLoaded() || clock.instant().isAfter(lastSuccess.plus(maxAge))) {
          refresh(true);
        }
      } catch (RuntimeException ex) {
        log.warn("JWKS background refresh failed: {}", ex.getMessage());
      }
    }, retryEvery.toMillis(), retryEvery.toMillis(), TimeUnit.MILLISECONDS);
    background = executor;
  }

  @Override
  public void close() {
    ScheduledExecutorService executor = background;
    if (executor != null) executor.shutdownNow();
  }

  public boolean isLoaded() {
    return !keys.isEmpty();
  }

  /** Key for this kid; on a miss, refetches at most once per minRefresh. */
  public Key find(String kid) {
    if (kid == null || kid.isBlank()) return null;
    Key hit = keys.get(kid);
    if (hit != null) return hit;
    return refresh(false) ? keys.get(kid) : null;
  }

  synchronized boolean refresh(boolean force) {
    Instant now = clock.instant();
    if (!force && now.isBefore(lastAttempt.plus(minRefresh))) return false;
    lastAttempt = now;
    try {
      Map<String, Key> parsed = parse(fetcher.fetch(uri));
      if (parsed.isEmpty()) {
        log.warn("JWKS at {} has no RSA or EC signing keys. Turn on asymmetric JWT signing keys "
            + "in Supabase (Project Settings -> JWT Keys).", uri);
        return false;
      }
      keys = Map.copyOf(parsed);
      lastSuccess = now;
      log.info("Loaded {} Supabase signing key(s): {}", parsed.size(), parsed.keySet());
      return true;
    } catch (Exception ex) {
      log.warn("JWKS fetch from {} failed: {}", uri, ex.getMessage());
      return false;
    }
  }

  Map<String, Key> parse(String body) throws Exception {
    JsonNode root = json.readTree(body == null ? "{}" : body);
    Map<String, Key> out = new HashMap<>();
    for (JsonNode jwk : root.path("keys")) {
      String kid = jwk.path("kid").asText("");
      String kty = jwk.path("kty").asText("");
      if (kid.isEmpty() || !"sig".equals(jwk.path("use").asText("sig"))) continue;
      try {
        if ("RSA".equals(kty)) {
          PublicKey key = KeyFactory.getInstance("RSA")
              .generatePublic(new RSAPublicKeySpec(uint(jwk, "n"), uint(jwk, "e")));
          out.put(kid, new Key(kid, kty, jwk.path("alg").asText("RS256"), key));
        } else if ("EC".equals(kty) && "P-256".equals(jwk.path("crv").asText(""))) {
          AlgorithmParameters params = AlgorithmParameters.getInstance("EC");
          params.init(new ECGenParameterSpec("secp256r1"));
          ECParameterSpec curve = params.getParameterSpec(ECParameterSpec.class);
          PublicKey key = KeyFactory.getInstance("EC").generatePublic(
              new ECPublicKeySpec(new ECPoint(uint(jwk, "x"), uint(jwk, "y")), curve));
          out.put(kid, new Key(kid, kty, jwk.path("alg").asText("ES256"), key));
        }
        // Symmetric (oct) keys are ignored on purpose: HS256 tokens are never accepted.
      } catch (Exception ex) {
        log.warn("Skipping unreadable JWKS key {}: {}", kid, ex.getMessage());
      }
    }
    return out;
  }

  private static BigInteger uint(JsonNode jwk, String field) {
    String value = jwk.path(field).asText("");
    if (value.isEmpty()) throw new IllegalArgumentException("missing " + field);
    return new BigInteger(1, Base64.getUrlDecoder().decode(value));
  }
}
