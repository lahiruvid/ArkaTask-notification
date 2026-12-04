package com.arkatasks.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class EmployeeServiceTest {
  // 23:30 UTC on 1 Dec is already 2 Dec in Rome.
  static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-01T23:30:00Z"), ZoneOffset.UTC);
  static final JwtVerifier.VerifiedJwt MARIA = new JwtVerifier.VerifiedJwt("maria-jwt", "u1", "maria@gmail.com");
  static final JwtVerifier.VerifiedJwt ADMIN = new JwtVerifier.VerifiedJwt("admin-jwt", "u2", "lahiruvid@gmail.com");
  static final JwtVerifier.VerifiedJwt STRANGER = new JwtVerifier.VerifiedJwt("x-jwt", "u3", "x@gmail.com");

  final FakeSupabase supabase = new FakeSupabase();
  final NotificationFeed feed = new NotificationFeed(10);
  final EmployeeService service = new EmployeeService(supabase, CLOCK, ZoneId.of("Europe/Rome"), feed);

  EmployeeServiceTest() {
    supabase.access.put("maria-jwt", new SupabaseApi.Access("maria@gmail.com", "employee", "e1"));
    supabase.access.put("admin-jwt", new SupabaseApi.Access("lahiruvid@gmail.com", "admin", null));
    ObjectNode home = TestTokens.JSON.createObjectNode().put("employeeId", "e1").put("name", "Maria");
    supabase.homes.put("maria-jwt", home);
    ObjectNode details = TestTokens.JSON.createObjectNode()
        .put("apartmentId", "p1").put("date", "2026-12-02").put("employeeId", "e1")
        .put("employeeName", "Maria").put("apartmentName", "Via Roma 1");
    supabase.details.put("maria-jwt|p1|2026-12-02", details);
  }

  @Test
  void homeUsesTheRomeDate() {
    assertEquals("Maria", service.home(MARIA).path("name").asText());
    assertEquals(LocalDate.parse("2026-12-02"), supabase.lastToday);
  }

  @Test
  void homeRefusesPeopleNotOnTheAllowlistAndAdmins() {
    assertEquals(403, assertThrows(ApiException.class, () -> service.home(STRANGER)).status());
    assertEquals(403, assertThrows(ApiException.class, () -> service.home(ADMIN)).status());
  }

  @Test
  void homeRefusesArchivedEmployee() {
    supabase.homes.clear();
    assertEquals(403, assertThrows(ApiException.class, () -> service.home(MARIA)).status());
  }

  @Test
  void recordsACleanOnceAndRepeatsAreHarmless() {
    assertEquals("accepted", service.recordClean(MARIA, "p1", "2026-12-02"));
    assertEquals("already-recorded", service.recordClean(MARIA, " p1 ", "2026-12-02"));
    assertEquals(1, supabase.outbox.size());
    assertEquals("00:30", supabase.outbox.values().iterator().next().cleanTime());
  }

  @Test
  void refusesSomeoneElsesApartment() {
    assertEquals(403, assertThrows(ApiException.class, () -> service.recordClean(MARIA, "p9", "2026-12-02")).status());
    assertEquals(403, assertThrows(ApiException.class, () -> service.recordClean(STRANGER, "p1", "2026-12-02")).status());
    assertTrue(supabase.outbox.isEmpty());
  }

  @Test
  void validatesInputBeforeCallingSupabase() {
    assertEquals(400, assertThrows(ApiException.class, () -> service.recordClean(MARIA, "", "2026-12-02")).status());
    assertEquals(400, assertThrows(ApiException.class, () -> service.recordClean(MARIA, "p1", "02/12/2026")).status());
    assertEquals(400, assertThrows(ApiException.class, () -> service.recordClean(MARIA, "p1", "2026-12-05")).status());
    assertEquals(400, assertThrows(ApiException.class, () -> service.recordClean(MARIA, "x".repeat(101), "2026-12-02")).status());
    assertFalse(supabase.calls.contains("clean_details"));
  }

  @Test
  void notificationsAreForAdminsOnly() {
    assertEquals(0, service.latest(ADMIN).size());
    assertEquals(403, assertThrows(ApiException.class, () -> service.latest(MARIA)).status());
  }
}
