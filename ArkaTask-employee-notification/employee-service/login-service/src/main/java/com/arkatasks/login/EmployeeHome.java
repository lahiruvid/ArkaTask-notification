package com.arkatasks.login;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Builds the employee's start screen. The JWT has already passed JwtVerifier; Supabase checks
 * the allowlist again through the same JWT (my_access, employee_home). Plain Java for tests.
 */
public class EmployeeHome {
  private final SupabaseRpc supabase;
  private final Clock clock;
  private final ZoneId zone;

  public EmployeeHome(SupabaseRpc supabase, Clock clock, ZoneId zone) {
    this.supabase = supabase;
    this.clock = clock;
    this.zone = zone;
  }

  public JsonNode load(JwtVerifier.VerifiedJwt jwt) {
    SupabaseRpc.Access access = supabase.myAccess(jwt.token())
        .orElseThrow(() -> ApiException.forbidden("This Google account is not on the ArkaTasks access list."));
    if (access.admin()) {
      throw ApiException.forbidden("This is an owner account. Use Owner sign-in.");
    }
    LocalDate today = LocalDate.now(clock.withZone(zone));
    JsonNode home = supabase.call("employee_home",
        supabase.args().put("p_today", today.toString()).put("p_tomorrow", today.plusDays(1).toString()),
        jwt.token());
    if (home == null || !home.isObject()) {
      throw ApiException.forbidden("This Google account is not an active employee.");
    }
    return home;
  }
}
