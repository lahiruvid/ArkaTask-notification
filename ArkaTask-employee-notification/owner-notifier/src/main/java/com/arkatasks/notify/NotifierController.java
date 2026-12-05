package com.arkatasks.notify;

import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

/**
 * GET /api/notifications/latest for owners. JwtFilter has verified the Google-sign-in JWT; the
 * caller must also be an admin on the Supabase allowlist (checked with the same JWT).
 */
@RestController
public class NotifierController {
  private final OwnerNotifier notifier;
  private final SupabaseRpc supabase;

  public NotifierController(OwnerNotifier notifier, SupabaseRpc supabase) {
    this.notifier = notifier;
    this.supabase = supabase;
  }

  @GetMapping("/api/notifications/latest")
  public ResponseEntity<List<OwnerNotifier.Notice>> latest(
      @RequestAttribute(JwtFilter.ATTRIBUTE) JwtVerifier.VerifiedJwt jwt) {
    SupabaseRpc.Access access = supabase.myAccess(jwt.token())
        .orElseThrow(() -> ApiException.forbidden("This Google account is not on the ArkaTasks access list."));
    if (!access.admin()) throw ApiException.forbidden("Only owners can see notifications.");
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(notifier.latest());
  }

  @ExceptionHandler(ApiException.class)
  ResponseEntity<Map<String, String>> apiError(ApiException ex) {
    return ResponseEntity.status(ex.status()).cacheControl(CacheControl.noStore())
        .body(Map.of("error", ex.getMessage()));
  }
}
