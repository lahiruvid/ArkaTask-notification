package com.arkatasks.notify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.time.Clock;
import java.util.Base64;

/**
 * Checks a Supabase Auth access token (issued after Google sign-in) on every API call, offline:
 * RS256 or ES256 signature against the project's JWKS (alg must match the key), exp required,
 * nbf honoured, iss and aud exact, role "authenticated", small clock skew.
 * HS256 and alg=none tokens are always refused. Uses only the JDK's crypto.
 */
public class JwtVerifier {
  /** A token that passed every check. */
  public record VerifiedJwt(String token, String subject, String email) {}

  private static final int MAX_TOKEN_LENGTH = 8192;

  private final JwksCache jwks;
  private final String issuer;
  private final String audience;
  private final long skewSeconds;
  private final Clock clock;
  private final ObjectMapper json;

  public JwtVerifier(JwksCache jwks, String issuer, String audience, long skewSeconds, Clock clock,
      ObjectMapper json) {
    this.jwks = jwks;
    this.issuer = issuer;
    this.audience = audience;
    this.skewSeconds = skewSeconds;
    this.clock = clock;
    this.json = json;
  }

  /** @param authorization the raw Authorization header */
  public VerifiedJwt verify(String authorization) {
    String token = bearer(authorization);
    if (!jwks.isLoaded()) {
      throw ApiException.unavailable("Sign-in keys are not loaded yet. Try again in a minute.");
    }
    String[] parts = token.split("\\.", -1);
    if (parts.length != 3 || parts[0].isEmpty() || parts[1].isEmpty() || parts[2].isEmpty()) {
      throw ApiException.unauthorized();
    }
    JsonNode header = decode(parts[0]);
    JsonNode claims = decode(parts[1]);
    byte[] signature = base64Url(parts[2]);

    String alg = header.path("alg").asText("");
    JwksCache.Key key = jwks.find(header.path("kid").asText(""));
    if (key == null || !alg.equals(key.alg())) throw ApiException.unauthorized();
    String javaAlg;
    if ("RS256".equals(alg) && "RSA".equals(key.kty())) {
      javaAlg = "SHA256withRSA";
    } else if ("ES256".equals(alg) && "EC".equals(key.kty()) && signature.length == 64) {
      javaAlg = "SHA256withECDSAinP1363Format";
    } else {
      throw ApiException.unauthorized();
    }
    try {
      Signature verifier = Signature.getInstance(javaAlg);
      verifier.initVerify(key.publicKey());
      verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
      if (!verifier.verify(signature)) throw ApiException.unauthorized();
    } catch (ApiException ex) {
      throw ex;
    } catch (Exception ex) {
      throw ApiException.unauthorized();
    }

    long now = clock.instant().getEpochSecond();
    if (!claims.path("exp").canConvertToLong() || claims.path("exp").asLong() + skewSeconds < now) {
      throw ApiException.unauthorized();
    }
    if (claims.has("nbf") && claims.path("nbf").asLong(Long.MAX_VALUE) - skewSeconds > now) {
      throw ApiException.unauthorized();
    }
    if (!issuer.equals(claims.path("iss").asText(""))) throw ApiException.unauthorized();
    if (!audienceMatches(claims.path("aud"))) throw ApiException.unauthorized();
    if (!"authenticated".equals(claims.path("role").asText(""))) throw ApiException.unauthorized();
    String subject = claims.path("sub").asText("");
    if (subject.isBlank()) throw ApiException.unauthorized();
    return new VerifiedJwt(token, subject, claims.path("email").asText(""));
  }

  private boolean audienceMatches(JsonNode aud) {
    if (aud.isTextual()) return audience.equals(aud.asText());
    if (aud.isArray()) {
      for (JsonNode one : aud) {
        if (audience.equals(one.asText())) return true;
      }
    }
    return false;
  }

  private static String bearer(String authorization) {
    if (authorization == null) throw ApiException.unauthorized();
    String value = authorization.trim();
    if (value.length() < 8 || value.length() > MAX_TOKEN_LENGTH
        || !value.regionMatches(true, 0, "Bearer ", 0, 7)) {
      throw ApiException.unauthorized();
    }
    return value.substring(7).trim();
  }

  private JsonNode decode(String part) {
    try {
      JsonNode node = json.readTree(base64Url(part));
      if (node == null || !node.isObject()) throw ApiException.unauthorized();
      return node;
    } catch (ApiException ex) {
      throw ex;
    } catch (Exception ex) {
      throw ApiException.unauthorized();
    }
  }

  private static byte[] base64Url(String part) {
    try {
      return Base64.getUrlDecoder().decode(part);
    } catch (IllegalArgumentException ex) {
      throw ApiException.unauthorized();
    }
  }
}
