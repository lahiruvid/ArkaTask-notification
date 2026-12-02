package com.arkatasks.clean;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;

/**
 * "I have cleaned this place". The JWT has already passed JwtVerifier. Supabase checks, with the
 * same JWT, that the caller is an active employee on the allowlist and that the apartment is
 * theirs on that day (clean_details). The checked event then goes to Kafka; the request waits
 * for the broker's ack. Plain Java so it is tested without Spring or Kafka.
 */
public class CleanTaps {
  /** Sends one event to Kafka and waits for the ack. Throws ApiException(503) on failure. */
  public interface Publisher {
    void publish(String key, String json);
  }

  private static final DateTimeFormatter HH_MM = DateTimeFormatter.ofPattern("HH:mm");

  private final SupabaseRpc supabase;
  private final Publisher publisher;
  private final Clock clock;
  private final ZoneId zone;

  public CleanTaps(SupabaseRpc supabase, Publisher publisher, Clock clock, ZoneId zone) {
    this.supabase = supabase;
    this.publisher = publisher;
    this.clock = clock;
    this.zone = zone;
  }

  /** @return the event sent to Kafka (outbox row shape plus cleanTime) */
  public JsonNode record(JwtVerifier.VerifiedJwt jwt, String apartmentId, String dateText) {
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
    JsonNode details = supabase.call("clean_details",
        supabase.args().put("p_apartment_id", apartment).put("p_date", date.toString()), jwt.token());
    if (details == null || !details.isObject()) {
      throw ApiException.forbidden("This apartment is not on your list for that day.");
    }
    ObjectNode event = ((ObjectNode) details).deepCopy();
    event.put("cleanTime", LocalTime.now(clock.withZone(zone)).format(HH_MM));
    publisher.publish(keyOf(event), event.toString());
    return event;
  }

  /** Kafka key: one partition order per employee, apartment and day. */
  static String keyOf(JsonNode event) {
    return event.path("employeeId").asText() + ":" + event.path("apartmentId").asText() + ":"
        + event.path("date").asText();
  }
}
