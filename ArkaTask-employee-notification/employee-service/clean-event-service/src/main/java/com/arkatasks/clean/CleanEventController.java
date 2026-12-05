package com.arkatasks.clean;

import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** POST /api/cleans. JwtFilter has already verified the Google-sign-in JWT. */
@RestController
public class CleanEventController {
  /** Body of POST /api/cleans. */
  public record CleanRequest(String apartmentId, String date) {}

  private final CleanTaps taps;

  public CleanEventController(CleanTaps taps) {
    this.taps = taps;
  }

  @PostMapping("/api/cleans")
  public ResponseEntity<Map<String, String>> markClean(
      @RequestAttribute(JwtFilter.ATTRIBUTE) JwtVerifier.VerifiedJwt jwt, @RequestBody CleanRequest body) {
    taps.record(jwt, body.apartmentId(), body.date());
    // Kafka has the event; the outbox ignores a repeat tap, so a retry is always safe.
    return ResponseEntity.status(202).cacheControl(CacheControl.noStore()).body(Map.of("status", "accepted"));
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
