package com.arkatasks.clean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class OutboxTest {
  static final String TOKEN = "t".repeat(40);
  static final String ROW = "{\"apartment_id\":\"p1\",\"date\":\"2026-12-02\",\"employee_id\":\"e1\","
      + "\"employee_name\":\"Maria\",\"employee_phone\":\"+39 333\",\"apartment_name\":\"Via Roma 1\","
      + "\"clean_time\":\"10:15\",\"status\":\"PENDING\"}";

  final FakePostgrest supabase = new FakePostgrest();
  final Outbox outbox = new Outbox(supabase.rpc(), TOKEN, TestTokens.JSON, 20);
  final List<String> sent = new ArrayList<>();

  OutboxTest() throws Exception {}

  @AfterEach
  void stop() {
    supabase.close();
  }

  @Test
  void storeUsesTheRelayTokenAndNoUserJwt() throws Exception {
    supabase.replies.put("/rest/v1/rpc/outbox_store", "\"accepted\"");
    assertEquals("accepted", outbox.store("{\"apartmentId\":\"p1\",\"date\":\"2026-12-02\",\"employeeId\":\"e1\",\"cleanTime\":\"10:15\"}"));
    FakePostgrest.Call call = supabase.callsTo("outbox_store").get(0);
    assertNull(call.authorization(), "publishable key is not sent as a bearer");
    assertTrue(call.body().contains("\"p_token\":\"" + TOKEN + "\""));
    assertTrue(call.body().contains("\"p_clean_time\":\"10:15\""));
  }

  @Test
  void storeFailsWhenSupabaseRefusesSoKafkaRedelivers() {
    supabase.statuses.put("/rest/v1/rpc/outbox_store", 403);
    assertThrows(ApiException.class, () -> outbox.store("{\"apartmentId\":\"p1\"}"));
  }

  @Test
  void relayPublishesThenMarksRelayed() {
    supabase.replies.put("/rest/v1/rpc/outbox_pending", "[" + ROW + "]");
    supabase.replies.put("/rest/v1/rpc/outbox_mark_relayed", "true");
    assertEquals(1, outbox.relayOnce(sent::add));
    assertEquals(1, sent.size());
    assertTrue(sent.get(0).contains("\"apartmentName\":\"Via Roma 1\""));
    assertTrue(supabase.callsTo("outbox_mark_relayed").get(0).body().contains("\"p_employee_id\":\"e1\""));
  }

  @Test
  void rabbitDownLeavesTheRowPending() {
    supabase.replies.put("/rest/v1/rpc/outbox_pending", "[" + ROW + "]");
    assertEquals(0, outbox.relayOnce(json -> { throw new IllegalStateException("no confirm"); }));
    assertTrue(supabase.callsTo("outbox_mark_relayed").isEmpty());
  }

  @Test
  void supabaseDownSkipsTheRun() {
    supabase.statuses.put("/rest/v1/rpc/outbox_pending", 500);
    assertEquals(0, outbox.relayOnce(sent::add));
    assertTrue(sent.isEmpty());
  }
}
