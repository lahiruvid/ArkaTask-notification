package com.arkatasks.app;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** In-memory stand-in for the Supabase functions, keyed by the JWT string. */
class FakeSupabase implements SupabaseApi {
  final Map<String, Access> access = new LinkedHashMap<>();
  final Map<String, ObjectNode> homes = new LinkedHashMap<>();
  /** jwt|apartment|date -> details */
  final Map<String, ObjectNode> details = new LinkedHashMap<>();
  final Map<String, OutboxRow> outbox = new LinkedHashMap<>();
  final List<String> relayed = new ArrayList<>();
  final List<String> calls = new ArrayList<>();
  LocalDate lastToday;
  boolean failMark;

  @Override
  public Optional<Access> myAccess(String userJwt) {
    calls.add("my_access");
    return Optional.ofNullable(access.get(userJwt));
  }

  @Override
  public JsonNode employeeHome(String userJwt, LocalDate today, LocalDate tomorrow) {
    calls.add("employee_home");
    lastToday = today;
    ObjectNode home = homes.get(userJwt);
    return home == null ? NullNode.getInstance() : home;
  }

  @Override
  public JsonNode cleanDetails(String userJwt, String apartmentId, LocalDate date) {
    calls.add("clean_details");
    ObjectNode found = details.get(userJwt + "|" + apartmentId + "|" + date);
    return found == null ? NullNode.getInstance() : found;
  }

  @Override
  public String outboxStore(JsonNode row, String cleanTime) {
    calls.add("outbox_store");
    OutboxRow stored = new OutboxRow(row.path("apartmentId").asText(), LocalDate.parse(row.path("date").asText()),
        row.path("employeeId").asText(), row.path("employeeName").asText(), null,
        row.path("apartmentName").asText(), cleanTime, "now");
    return outbox.putIfAbsent(stored.key(), stored) == null ? "accepted" : "already-recorded";
  }

  @Override
  public List<OutboxRow> outboxPending(int limit) {
    return outbox.values().stream().filter(r -> !relayed.contains(r.key())).limit(limit).toList();
  }

  @Override
  public boolean outboxMarkRelayed(OutboxRow row) {
    if (failMark) throw ApiException.unavailable("down");
    if (relayed.contains(row.key())) return false;
    relayed.add(row.key());
    return true;
  }
}
