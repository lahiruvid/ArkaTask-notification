package com.arkatasks.clean;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Transactional outbox in Supabase (clean_outbox), reached through token-checked functions.
 * store(): the Kafka listener writes each event as PENDING; a failure throws so Kafka redelivers.
 * relayOnce(): PENDING rows go to RabbitMQ (publisher confirm), and only then are marked RELAYED.
 * A crash between the two repeats the notice rather than losing it. Plain Java for tests.
 */
public class Outbox {
  /** Publishes one notice to RabbitMQ and waits for the broker's confirm. */
  public interface Notifier {
    void send(String json) throws Exception;
  }

  private static final Logger log = LoggerFactory.getLogger(Outbox.class);

  private final SupabaseRpc supabase;
  private final String relayToken;
  private final ObjectMapper json;
  private final int batchSize;

  public Outbox(SupabaseRpc supabase, String relayToken, ObjectMapper json, int batchSize) {
    this.supabase = supabase;
    this.relayToken = relayToken;
    this.json = json;
    this.batchSize = batchSize;
  }

  /** @return "accepted" or "already-recorded" */
  public String store(String payload) throws Exception {
    JsonNode event = json.readTree(payload);
    ObjectNode args = supabase.args().put("p_token", relayToken);
    args.set("p_row", event);
    args.put("p_clean_time", event.path("cleanTime").asText(null));
    return supabase.call("outbox_store", args, null).asText("");
  }

  /** @return rows marked RELAYED in this run */
  public int relayOnce(Notifier notifier) {
    JsonNode pending;
    try {
      pending = supabase.call("outbox_pending", supabase.args().put("p_token", relayToken).put("p_limit", batchSize), null);
    } catch (ApiException ex) {
      log.warn("Outbox relay could not read Supabase: {}", ex.getMessage());
      return 0;
    }
    int relayed = 0;
    for (JsonNode row : pending) {
      ObjectNode notice = json.createObjectNode()
          .put("apartmentId", row.path("apartment_id").asText())
          .put("apartmentName", row.path("apartment_name").asText(""))
          .put("date", row.path("date").asText())
          .put("time", row.path("clean_time").asText(""))
          .put("employeeId", row.path("employee_id").asText())
          .put("employeeName", row.path("employee_name").asText(""))
          .put("employeePhone", row.path("employee_phone").asText(""));
      try {
        notifier.send(notice.toString());
        boolean changed = supabase.call("outbox_mark_relayed", supabase.args()
            .put("p_token", relayToken)
            .put("p_apartment_id", notice.path("apartmentId").asText())
            .put("p_date", notice.path("date").asText())
            .put("p_employee_id", notice.path("employeeId").asText()), null).asBoolean(false);
        if (changed) relayed++;
      } catch (Exception ex) {
        // Keep the order: stop here and retry this row on the next run.
        log.warn("Outbox relay stopped at {}/{}: {}", notice.path("apartmentId").asText(),
            notice.path("date").asText(), ex.getMessage());
        break;
      }
    }
    return relayed;
  }
}
