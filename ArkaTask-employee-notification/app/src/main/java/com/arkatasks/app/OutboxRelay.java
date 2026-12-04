package com.arkatasks.app;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Transactional outbox relay. Polls PENDING clean taps from Supabase, notifies the owner side
 * (feed + log; owners also read clean_outbox directly), then marks each row RELAYED.
 * A crash between notify and mark only repeats the notification, which the feed de-duplicates.
 */
public class OutboxRelay {
  private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

  private final SupabaseApi supabase;
  private final NotificationFeed feed;
  private final int batchSize;

  public OutboxRelay(SupabaseApi supabase, NotificationFeed feed, int batchSize) {
    this.supabase = supabase;
    this.feed = feed;
    this.batchSize = batchSize;
  }

  /** @return how many rows were marked RELAYED */
  public int relayOnce() {
    List<SupabaseApi.OutboxRow> pending;
    try {
      pending = supabase.outboxPending(batchSize);
    } catch (ApiException ex) {
      log.warn("Outbox poll skipped: {}", ex.getMessage());
      return 0;
    }
    int relayed = 0;
    for (SupabaseApi.OutboxRow row : pending) {
      NotificationFeed.Notice notice = NotificationFeed.from(row);
      if (feed.add(notice)) {
        log.info("Owner notification: {}", notice.message());
      }
      try {
        if (supabase.outboxMarkRelayed(row)) relayed++;
      } catch (ApiException ex) {
        log.warn("Could not mark {} relayed, will retry: {}", row.key(), ex.getMessage());
        break;
      }
    }
    return relayed;
  }
}
