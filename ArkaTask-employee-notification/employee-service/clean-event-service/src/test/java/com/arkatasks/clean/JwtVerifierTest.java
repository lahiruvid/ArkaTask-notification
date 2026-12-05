package com.arkatasks.clean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class JwtVerifierTest {
  private final TestTokens tokens;
  private final JwtVerifier verifier;

  JwtVerifierTest() throws Exception {
    tokens = new TestTokens();
    verifier = tokens.verifier();
  }

  private void refused(String authorization) {
    ApiException ex = assertThrows(ApiException.class, () -> verifier.verify(authorization));
    assertEquals(401, ex.status());
  }

  @Test
  void acceptsRs256FromGoogleSignIn() throws Exception {
    JwtVerifier.VerifiedJwt jwt = verifier.verify("Bearer " + tokens.rs256(TestTokens.claims()));
    assertEquals("user-1", jwt.subject());
    assertEquals("maria@gmail.com", jwt.email());
  }

  @Test
  void acceptsEs256() throws Exception {
    assertEquals("user-1", verifier.verify("Bearer " + tokens.es256(TestTokens.claims())).subject());
  }

  @Test
  void acceptsAudienceArray() throws Exception {
    Map<String, Object> claims = TestTokens.claims();
    claims.put("aud", List.of("other", "authenticated"));
    assertEquals("user-1", verifier.verify("Bearer " + tokens.rs256(claims)).subject());
  }

  @Test
  void refusesMissingOrMalformedHeader() {
    refused(null);
    refused("");
    refused("Basic abc");
    refused("Bearer ");
    refused("Bearer a.b");
    refused("Bearer !!!.@@@.###");
  }

  @Test
  void refusesExpiredToken() throws Exception {
    Map<String, Object> claims = TestTokens.claims();
    claims.put("exp", TestTokens.NOW.getEpochSecond() - 31);
    refused("Bearer " + tokens.rs256(claims));
  }

  @Test
  void allowsSmallClockSkew() throws Exception {
    Map<String, Object> claims = TestTokens.claims();
    claims.put("exp", TestTokens.NOW.getEpochSecond() - 10);
    assertEquals("user-1", verifier.verify("Bearer " + tokens.rs256(claims)).subject());
  }

  @Test
  void refusesMissingExp() throws Exception {
    Map<String, Object> claims = TestTokens.claims();
    claims.remove("exp");
    refused("Bearer " + tokens.rs256(claims));
  }

  @Test
  void refusesNotYetValid() throws Exception {
    Map<String, Object> claims = TestTokens.claims();
    claims.put("nbf", TestTokens.NOW.getEpochSecond() + 120);
    refused("Bearer " + tokens.rs256(claims));
  }

  @Test
  void refusesOtherProjectOrAudienceOrRole() throws Exception {
    Map<String, Object> claims = TestTokens.claims();
    claims.put("iss", "https://zzzzzzzzzzzzzzzzzzzz.supabase.co/auth/v1");
    refused("Bearer " + tokens.rs256(claims));
    claims = TestTokens.claims();
    claims.put("aud", "anon");
    refused("Bearer " + tokens.rs256(claims));
    claims = TestTokens.claims();
    claims.put("role", "anon");
    refused("Bearer " + tokens.rs256(claims));
    claims = TestTokens.claims();
    claims.put("role", "service_role");
    refused("Bearer " + tokens.rs256(claims));
    claims = TestTokens.claims();
    claims.put("sub", "");
    refused("Bearer " + tokens.rs256(claims));
  }

  @Test
  void refusesTamperedPayload() throws Exception {
    String token = tokens.rs256(TestTokens.claims());
    String[] parts = token.split("\\.");
    Map<String, Object> claims = TestTokens.claims();
    claims.put("email", "lahiruvid@gmail.com");
    String forged = parts[0] + "." + TestTokens.b64(TestTokens.JSON.writeValueAsBytes(claims)) + "." + parts[2];
    refused("Bearer " + forged);
  }

  @Test
  void refusesAlgNoneAndHmac() throws Exception {
    refused("Bearer " + TestTokens.unsigned(Map.of("alg", "none", "kid", "rsa-1"), TestTokens.claims()));
    // HS256 signed with the "public" RSA modulus or an oct key: never accepted.
    refused("Bearer " + TestTokens.unsigned(Map.of("alg", "HS256", "kid", "hmac-1"), TestTokens.claims()) + "c2ln");
  }

  @Test
  void refusesAlgorithmThatDoesNotMatchTheKey() throws Exception {
    // RS256 header pointing at the EC key, and ES256 header pointing at the RSA key.
    String rsOnEc = tokens.sign(Map.of("alg", "RS256", "kid", "ec-1"), TestTokens.claims(), "SHA256withRSA", tokens.rsa);
    refused("Bearer " + rsOnEc);
    String esOnRsa = tokens.sign(Map.of("alg", "ES256", "kid", "rsa-1"), TestTokens.claims(),
        "SHA256withECDSAinP1363Format", tokens.ec);
    refused("Bearer " + esOnRsa);
  }

  @Test
  void refusesUnknownKid() throws Exception {
    refused("Bearer " + tokens.sign(Map.of("alg", "RS256", "kid", "nope"), TestTokens.claims(),
        "SHA256withRSA", tokens.rsa));
  }

  @Test
  void answers503WhileKeysAreNotLoaded() throws Exception {
    JwksCache empty = new JwksCache(java.net.URI.create(TestTokens.ISSUER + "/.well-known/jwks.json"),
        uri -> { throw new IllegalStateException("offline"); }, TestTokens.JSON, Duration.ofSeconds(60),
        TestTokens.CLOCK);
    JwtVerifier offline = new JwtVerifier(empty, TestTokens.ISSUER, "authenticated", 30, TestTokens.CLOCK,
        TestTokens.JSON);
    ApiException ex = assertThrows(ApiException.class,
        () -> offline.verify("Bearer " + tokens.rs256(TestTokens.claims())));
    assertEquals(503, ex.status());
  }
}
