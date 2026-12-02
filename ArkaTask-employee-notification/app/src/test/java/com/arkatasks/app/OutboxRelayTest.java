package com.arkatasks.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class OutboxRelayTest {
  final FakeSupabase supabase = new FakeSupabase();
  final NotificationFeed feed = new NotificationFeed(2);
  final OutboxRelay relay = new OutboxRelay(supabase, feed, 20);

  void pending(String apartment, String employee) {
    SupabaseApi.OutboxRow row = new SupabaseApi.OutboxRow(apartment, LocalDate.parse("2026-12-02"), employee,
        "Maria", null, "Place " + apartment, "10:15", "now");
    supabase.outbox.put(row.key(), row);
  }

  @Test
  void relaysEachPendingRowOnce() {
    pending("p1", "e1");
    pending("p2", "e1");
    assertEquals(2, relay.relayOnce());
    assertEquals(0, relay.relayOnce());
    assertEquals(2, feed.latest().size());
    assertEquals("Maria cleaned Place p2 on 2026-12-02 at 10:15.", feed.latest().get(0).message());
  }

  @Test
  void aFailedMarkIsRetriedWithoutADuplicateNotice() {
    pending("p1", "e1");
    supabase.failMark = true;
    assertEquals(0, relay.relayOnce());
    supabase.failMark = false;
    assertEquals(1, relay.relayOnce());
    assertEquals(1, feed.latest().size());
  }

  @Test
  void feedKeepsOnlyTheNewest() {
    pending("p1", "e1");
    pending("p2", "e1");
    pending("p3", "e1");
    relay.relayOnce();
    assertEquals(2, feed.latest().size());
    assertTrue(feed.latest().stream().noneMatch(n -> n.apartmentName().equals("Place p1")));
  }
}
