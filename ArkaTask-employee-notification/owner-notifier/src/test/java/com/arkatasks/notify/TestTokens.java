package com.arkatasks.notify;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Test keys, a JWKS document and signed Supabase-style tokens. */
final class TestTokens {
  static final String ISSUER = "https://abcdefghijklmnopqrst.supabase.co/auth/v1";
  static final Instant NOW = Instant.parse("2026-12-02T09:00:00Z");
  static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
  static final ObjectMapper JSON = new ObjectMapper();

  final KeyPair rsa;
  final KeyPair ec;

  TestTokens() throws Exception {
    KeyPairGenerator rsaGen = KeyPairGenerator.getInstance("RSA");
    rsaGen.initialize(2048);
    rsa = rsaGen.generateKeyPair();
    KeyPairGenerator ecGen = KeyPairGenerator.getInstance("EC");
    ecGen.initialize(new ECGenParameterSpec("secp256r1"));
    ec = ecGen.generateKeyPair();
  }

  String jwks() throws Exception {
    RSAPublicKey r = (RSAPublicKey) rsa.getPublic();
    ECPublicKey e = (ECPublicKey) ec.getPublic();
    return JSON.writeValueAsString(Map.of("keys", List.of(
        Map.of("kid", "rsa-1", "kty", "RSA", "alg", "RS256", "use", "sig",
            "n", b64(unsigned(r.getModulus())), "e", b64(unsigned(r.getPublicExponent()))),
        Map.of("kid", "ec-1", "kty", "EC", "alg", "ES256", "use", "sig", "crv", "P-256",
            "x", b64(pad32(e.getW().getAffineX())), "y", b64(pad32(e.getW().getAffineY()))),
        Map.of("kid", "hmac-1", "kty", "oct", "alg", "HS256", "k", b64("secret".getBytes())))));
  }

  JwksCache cache() throws Exception {
    String body = jwks();
    JwksCache cache = new JwksCache(java.net.URI.create(ISSUER + "/.well-known/jwks.json"),
        uri -> body, JSON, Duration.ofSeconds(60), CLOCK);
    cache.refresh(true);
    return cache;
  }

  JwtVerifier verifier() throws Exception {
    return new JwtVerifier(cache(), ISSUER, "authenticated", 30, CLOCK, JSON);
  }

  static Map<String, Object> claims() {
    Map<String, Object> claims = new LinkedHashMap<>();
    claims.put("iss", ISSUER);
    claims.put("aud", "authenticated");
    claims.put("sub", "user-1");
    claims.put("role", "authenticated");
    claims.put("email", "maria@gmail.com");
    claims.put("exp", NOW.getEpochSecond() + 3600);
    claims.put("iat", NOW.getEpochSecond());
    return claims;
  }

  String rs256(Map<String, Object> claims) throws Exception {
    return sign(Map.of("alg", "RS256", "kid", "rsa-1", "typ", "JWT"), claims, "SHA256withRSA", rsa);
  }

  String es256(Map<String, Object> claims) throws Exception {
    return sign(Map.of("alg", "ES256", "kid", "ec-1", "typ", "JWT"), claims,
        "SHA256withECDSAinP1363Format", ec);
  }

  String sign(Map<String, Object> header, Map<String, Object> claims, String javaAlg, KeyPair key)
      throws Exception {
    String input = b64(JSON.writeValueAsBytes(header)) + "." + b64(JSON.writeValueAsBytes(claims));
    Signature signer = Signature.getInstance(javaAlg);
    signer.initSign(key.getPrivate());
    signer.update(input.getBytes(StandardCharsets.US_ASCII));
    return input + "." + b64(signer.sign());
  }

  static String unsigned(Map<String, Object> header, Map<String, Object> claims) throws Exception {
    return b64(JSON.writeValueAsBytes(header)) + "." + b64(JSON.writeValueAsBytes(claims)) + ".";
  }

  static String b64(byte[] bytes) {
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
  }

  private static byte[] unsigned(BigInteger value) {
    byte[] bytes = value.toByteArray();
    return bytes[0] == 0 ? Arrays.copyOfRange(bytes, 1, bytes.length) : bytes;
  }

  private static byte[] pad32(BigInteger value) {
    byte[] raw = unsigned(value);
    byte[] out = new byte[32];
    System.arraycopy(raw, 0, out, 32 - raw.length, raw.length);
    return out;
  }
}
