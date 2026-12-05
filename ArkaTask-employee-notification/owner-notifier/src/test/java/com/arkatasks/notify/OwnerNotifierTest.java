package com.arkatasks.notify;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class OwnerNotifierTest {
  final OwnerNotifier notifier = new OwnerNotifier(TestTokens.JSON, 2);

  static String event(String apartment, String phone) {
    return "{\"apartmentId\":\"" + apartment + "\",\"apartmentName\":\"Place " + apartment + "\",\"date\":\"2026-12-02\","
        + "\"time\":\"10:15\",\"employeeId\":\"e1\",\"employeeName\":\"Maria\",\"employeePhone\":\"" + phone + "\"}";
  }

  @Test
  void buildsTheOwnerNotice() throws Exception {
    assertTrue(notifier.onClean(event("p1", "+39 333 111 2222")));
    OwnerNotifier.Notice notice = notifier.latest().get(0);
    assertEquals("Maria cleaned Place p1 on 2026-12-02 at 10:15.", notice.message());
    assertTrue(notice.whatsappUrl().startsWith("https://wa.me/393331112222?text="));
  }

  @Test
  void ignoresRedeliveriesAndKeepsOnlyTheNewest() throws Exception {
    notifier.onClean(event("p1", ""));
    assertFalse(notifier.onClean(event("p1", "")));
    notifier.onClean(event("p2", ""));
    notifier.onClean(event("p3", ""));
    assertEquals(2, notifier.latest().size());
    assertEquals("Place p3", notifier.latest().get(0).apartmentName());
    assertEquals("", notifier.latest().get(0).whatsappUrl());
  }
}
