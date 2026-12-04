package com.arkatasks.app;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Polls the Supabase outbox on a fixed delay (default 15 s). */
@Component
public class RelayScheduler {
  private final OutboxRelay relay;

  public RelayScheduler(OutboxRelay relay) {
    this.relay = relay;
  }

  @Scheduled(initialDelayString = "${arkatasks.outbox.initial-delay-ms:20000}",
      fixedDelayString = "${arkatasks.outbox.poll-ms:15000}")
  public void poll() {
    relay.relayOnce();
  }
}
