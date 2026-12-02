package com.arkatasks.clean;

import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Spring wiring for the outbox: Kafka listener -> Supabase, scheduled relay -> RabbitMQ. */
@Component
public class CleanOutbox {
  private final Outbox outbox;
  private final RabbitTemplate rabbit;

  public CleanOutbox(Outbox outbox, RabbitTemplate rabbit) {
    this.outbox = outbox;
    this.rabbit = rabbit;
  }

  /** Throws when Supabase refuses or is down, so Kafka redelivers with back-off. */
  @KafkaListener(topics = MessagingConfig.TOPIC, groupId = "${app.outbox.consumer-group:clean-event-outbox}")
  public void store(String payload) throws Exception {
    outbox.store(payload);
  }

  @Scheduled(
      initialDelayString = "${app.outbox.relay-initial-delay-ms:15000}",
      fixedDelayString = "${app.outbox.relay-interval-ms:5000}")
  public void relay() {
    outbox.relayOnce(body -> rabbit.invoke(operations -> {
      operations.convertAndSend(MessagingConfig.QUEUE, body);
      operations.waitForConfirmsOrDie(5_000);
      return null;
    }));
  }
}
