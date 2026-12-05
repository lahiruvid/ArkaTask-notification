package com.arkatasks.notify;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns each relayed clean tap from RabbitMQ into an owner notice. Keeps the latest notices in
 * memory (a few kilobytes), newest first, without duplicates. Plain Java so it is tested alone.
 */
public class OwnerNotifier {
  /** One notice for the owner. whatsappUrl opens a chat with the employee (may be empty). */
  public record Notice(String key, String apartmentName, String employeeName, String date, String time,
      String message, String whatsappUrl) {}

  private static final Logger log = LoggerFactory.getLogger(OwnerNotifier.class);

  private final ObjectMapper json;
  private final int capacity;
  private final Deque<Notice> notices = new ArrayDeque<>();

  public OwnerNotifier(ObjectMapper json, int capacity) {
    this.json = json;
    this.capacity = capacity;
  }

  /** @return false for a repeat of a notice already kept (relay redelivery) */
  public boolean onClean(String body) throws Exception {
    JsonNode event = json.readTree(body);
    String apartment = text(event, "apartmentName", text(event, "apartmentId", "an apartment"));
    String employee = text(event, "employeeName", "An employee");
    String date = text(event, "date", "");
    String time = text(event, "time", "");
    String key = text(event, "apartmentId", "") + "|" + date + "|" + text(event, "employeeId", "");
    String message = employee + " cleaned " + apartment + (date.isEmpty() ? "" : " on " + date)
        + (time.isEmpty() ? "" : " at " + time) + ".";
    String phone = text(event, "employeePhone", "").replaceAll("\\D", "");
    String url = phone.length() < 8 ? ""
        : "https://wa.me/" + phone + "?text=" + URLEncoder.encode("Thanks for cleaning " + apartment, StandardCharsets.UTF_8);
    Notice notice = new Notice(key, apartment, employee, date, time, message, url);
    synchronized (notices) {
      if (notices.stream().anyMatch(n -> n.key().equals(key))) return false;
      notices.addFirst(notice);
      while (notices.size() > capacity) notices.removeLast();
    }
    log.info("Owner notification: {}", message);
    return true;
  }

  public List<Notice> latest() {
    synchronized (notices) {
      return new ArrayList<>(notices);
    }
  }

  private static String text(JsonNode node, String field, String fallback) {
    String value = node.path(field).asText("").trim();
    return value.isEmpty() ? fallback : value;
  }
}
