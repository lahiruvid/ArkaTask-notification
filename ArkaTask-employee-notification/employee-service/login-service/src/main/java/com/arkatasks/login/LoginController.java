package com.arkatasks.login;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

/** POST /api/login. JwtFilter has already verified the Google-sign-in JWT. */
@RestController
public class LoginController {
  private final EmployeeHome home;

  public LoginController(EmployeeHome home) {
    this.home = home;
  }

  @PostMapping("/api/login")
  public ResponseEntity<JsonNode> login(@RequestAttribute(JwtFilter.ATTRIBUTE) JwtVerifier.VerifiedJwt jwt) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(home.load(jwt));
  }

  @ExceptionHandler(ApiException.class)
  ResponseEntity<Map<String, String>> apiError(ApiException ex) {
    return ResponseEntity.status(ex.status()).cacheControl(CacheControl.noStore())
        .body(Map.of("error", ex.getMessage()));
  }
}
