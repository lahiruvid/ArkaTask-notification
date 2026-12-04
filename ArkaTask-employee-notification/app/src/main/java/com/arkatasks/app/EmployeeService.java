package com.arkatasks.app;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Employee actions. Every method gets a JWT that already passed JwtVerifier; Supabase then
 * applies the allowlist through the same JWT. Plain Java so it is tested without Spring.
 */
public class EmployeeService {
  private static final DateTimeFormatter CLEAN_TIME = DateTimeFormatter.ofPattern("HH:mm");

  private final SupabaseApi supabase;
  private final Clock clock;
  private final ZoneId zone;
  private final NotificationFeed feed;

  public EmployeeService(SupabaseApi supabase, Clock clock, ZoneId zone, NotificationFeed feed) {
    this.supabase = supabase;
    this.clock = clock;
    this.zone = zone;
    this.feed = feed;
  }

  /** Start screen: name, company WhatsApp, today's and tomorrow's apartments. */
  public JsonNode home(JwtVerifier.VerifiedJwt jwt) {
    SupabaseApi.Access access = supabase.myAccess(jwt.token())
        .orElseThrow(() -> ApiException.forbidden("This Google account is not on the ArkaTasks access list."));
    if (access.admin()) {
      throw ApiException.forbidden("This is an owner account. Use Owner sign-in.");
    }
    LocalDate today = LocalDate.now(clock.withZone(zone));
    JsonNode home = supabase.employeeHome(jwt.token(), today, today.plusDays(1));
    if (home == null || !home.isObject()) {
      throw ApiException.forbidden("This Google account is not an active employee.");
    }
    return home;
  }

  /**
   * "I have cleaned this place." Checks the apartment is the caller's on that date, then stores
   * the tap in the outbox (duplicates are harmless). The relay notifies the owner side.
   */
  public String recordClean(JwtVerifier.VerifiedJwt jwt, String apartmentId, String dateText) {
    String apartment = apartmentId == null ? "" : apartmentId.trim();
    if (apartment.isEmpty() || apartment.length() > 100) {
      throw ApiException.badRequest("apartmentId is required.");
    }
    LocalDate date;
    try {
      date = LocalDate.parse(dateText == null ? "" : dateText.trim());
    } catch (DateTimeParseException ex) {
      throw ApiException.badRequest("date must be YYYY-MM-DD.");
    }
    LocalDate today = LocalDate.now(clock.withZone(zone));
    long offset = ChronoUnit.DAYS.between(today, date);
    if (offset < -1 || offset > 1) {
      throw ApiException.badRequest("Only yesterday, today or tomorrow can be marked clean.");
    }
    JsonNode details = supabase.cleanDetails(jwt.token(), apartment, date);
    if (details == null || !details.isObject()) {
      throw ApiException.forbidden("This apartment is not on your list for that day.");
    }
    String time = LocalTime.now(clock.withZone(zone)).format(CLEAN_TIME);
    return supabase.outboxStore(details, time);
  }

  /** Latest relayed taps, for admins only. */
  public List<NotificationFeed.Notice> latest(JwtVerifier.VerifiedJwt jwt) {
    SupabaseApi.Access access = supabase.myAccess(jwt.token())
        .orElseThrow(() -> ApiException.forbidden("This Google account is not on the ArkaTasks access list."));
    if (!access.admin()) throw ApiException.forbidden("Only owners can see notifications.");
    return feed.latest();
  }
}
