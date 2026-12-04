package com.arkatasks.app;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** The last relayed clean taps, newest first, in memory (a few kilobytes). */
public class NotificationFeed {
  /** What the owner side sees for one tap. */
  public record Notice(String key, String apartmentName, String employeeName, String date,
      String cleanTime, String message) {}

  private final int capacity;
  private final Deque<Notice> notices = new ArrayDeque<>();

  public NotificationFeed(int capacity) {
    this.capacity = capacity;
  }

  public static Notice from(SupabaseApi.OutboxRow row) {
    String place = row.apartmentName().isBlank() ? row.apartmentId() : row.apartmentName();
    String who = row.employeeName().isBlank() ? "An employee" : row.employeeName();
    String at = row.cleanTime() == null ? "" : " at " + row.cleanTime();
    return new Notice(row.key(), place, who, row.date().toString(), row.cleanTime(),
        who + " cleaned " + place + " on " + row.date() + at + ".");
  }

  /** @return false when this tap is already in the feed */
  public synchronized boolean add(Notice notice) {
    if (notices.stream().anyMatch(n -> n.key().equals(notice.key()))) return false;
    notices.addFirst(notice);
    while (notices.size() > capacity) notices.removeLast();
    return true;
  }

  public synchronized List<Notice> latest() {
    return new ArrayList<>(notices);
  }
}
