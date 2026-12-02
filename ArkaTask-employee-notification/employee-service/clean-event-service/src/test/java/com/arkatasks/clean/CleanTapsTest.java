package com.arkatasks.clean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class CleanTapsTest {
  final FakePostgrest supabase = new FakePostgrest();
  final List<String> published = new ArrayList<>();
  final Clock clock = Clock.fixed(Instant.parse("2026-12-02T09:15:00Z"), ZoneOffset.UTC);
  final CleanTaps taps = new CleanTaps(supabase.rpc(), (key, json) -> published.add(key + " " + json), clock,
      ZoneId.of("Europe/Rome"));
  final JwtVerifier.VerifiedJwt maria = new JwtVerifier.VerifiedJwt("maria.jwt.x", "u1", "maria@gmail.com");

  CleanTapsTest() throws Exception {}

  @AfterEach
  void stop() {
    supabase.close();
  }

  @Test
  void checkedTapGoesToKafkaWithTheRomeTime() {
    supabase.replies.put("/rest/v1/rpc/clean_details",
        "{\"apartmentId\":\"p1\",\"date\":\"2026-12-02\",\"employeeId\":\"e1\",\"employeeName\":\"Maria\",\"apartmentName\":\"Via Roma 1\"}");
    JsonNode event = taps.record(maria, "p1", "2026-12-02");
    assertEquals("10:15", event.path("cleanTime").asText());
    assertEquals(1, published.size());
    assertTrue(published.get(0).startsWith("e1:p1:2026-12-02 "));
    assertEquals("Bearer maria.jwt.x", supabase.callsTo("clean_details").get(0).authorization());
  }

  @Test
  void someoneElsesApartmentNeverReachesKafka() {
    supabase.replies.put("/rest/v1/rpc/clean_details", "null");
    assertEquals(403, assertThrows(ApiException.class, () -> taps.record(maria, "p9", "2026-12-02")).status());
    assertTrue(published.isEmpty());
  }

  @Test
  void badInputIsRefusedBeforeSupabase() {
    assertEquals(400, assertThrows(ApiException.class, () -> taps.record(maria, " ", "2026-12-02")).status());
    assertEquals(400, assertThrows(ApiException.class, () -> taps.record(maria, "p1", "yesterday")).status());
    assertEquals(400, assertThrows(ApiException.class, () -> taps.record(maria, "p1", "2026-11-01")).status());
    assertTrue(supabase.calls.isEmpty());
  }

  @Test
  void kafkaDownIs503() {
    supabase.replies.put("/rest/v1/rpc/clean_details", "{\"apartmentId\":\"p1\",\"date\":\"2026-12-02\",\"employeeId\":\"e1\"}");
    CleanTaps failing = new CleanTaps(supabase.rpc(), (k, v) -> { throw ApiException.unavailable("down"); }, clock,
        ZoneId.of("Europe/Rome"));
    assertEquals(503, assertThrows(ApiException.class, () -> failing.record(maria, "p1", "2026-12-02")).status());
  }
}
