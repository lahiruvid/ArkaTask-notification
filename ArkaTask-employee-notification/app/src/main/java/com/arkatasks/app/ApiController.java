package com.arkatasks.app;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The three API endpoints. JwtFilter has already verified the JWT on every one. */
@RestController
public class ApiController {
  /** Body of POST /api/cleans. */
  public record CleanRequest(String apartmentId, String date) {}

  private final EmployeeService employees;

  public ApiController(EmployeeService employees) {
    this.employees = employees;
  }

  /** Employee start screen after Google sign-in. */
  @PostMapping("/api/login")
  public ResponseEntity<JsonNode> login(@RequestAttribute(JwtFilter.ATTRIBUTE) JwtVerifier.VerifiedJwt jwt) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(employees.home(jwt));
  }

  /** "I have cleaned this place." 202 for a new tap, 200 for a repeat. */
  @PostMapping("/api/cleans")
  public ResponseEntity<Map<String, String>> clean(
      @RequestAttribute(JwtFilter.ATTRIBUTE) JwtVerifier.VerifiedJwt jwt,
      @RequestBody CleanRequest body) {
    String status = employees.recordClean(jwt, body.apartmentId(), body.date());
    return ResponseEntity.status("accepted".equals(status) ? 202 : 200)
        .cacheControl(CacheControl.noStore())
        .body(Map.of("status", status));
  }

  /** Latest owner notifications (admins only). */
  @GetMapping("/api/notifications/latest")
  public ResponseEntity<List<NotificationFeed.Notice>> latest(
      @RequestAttribute(JwtFilter.ATTRIBUTE) JwtVerifier.VerifiedJwt jwt) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(employees.latest(jwt));
  }

  @ExceptionHandler(ApiException.class)
  ResponseEntity<Map<String, String>> apiError(ApiException ex) {
    return ResponseEntity.status(ex.status()).cacheControl(CacheControl.noStore())
        .body(Map.of("error", ex.getMessage()));
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ResponseEntity<Map<String, String>> unreadable(HttpMessageNotReadableException ex) {
    return ResponseEntity.badRequest().body(Map.of("error", "Send JSON: {\"apartmentId\": \"...\", \"date\": \"YYYY-MM-DD\"}"));
  }
}
