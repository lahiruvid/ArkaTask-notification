package com.arkatasks.e2e;

import static io.restassured.RestAssured.given;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import io.restassured.http.ContentType;
import io.restassured.response.Response;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Full journey against a running stack, through Nginx:
 * employee login -> clean tap -> Kafka -> Supabase outbox -> RabbitMQ -> owner notification.
 *
 * Needs two real Supabase access tokens from Google sign-in (copy them from the browser's
 * supabase-js session; they expire after about an hour):
 *   E2E_EMPLOYEE_JWT  an employee on the allowlist with a job today
 *   E2E_ADMIN_JWT     one of the admin Gmails (reads /api/notifications/latest)
 * Optional: E2E_BASE_URL (default http://127.0.0.1). Skipped when the tokens are not set.
 * Never use a service_role key.
 */
class EmployeeCleanJourneyTest {
  private final String baseUrl = env("E2E_BASE_URL", "http://127.0.0.1");
  private final String employeeJwt = env("E2E_EMPLOYEE_JWT", "");
  private final String adminJwt = env("E2E_ADMIN_JWT", "");

  @Test
  @Timeout(150)
  void employeeCleanTapReachesTheOwner() throws InterruptedException {
    assumeFalse(employeeJwt.isBlank() || adminJwt.isBlank(), "Set E2E_EMPLOYEE_JWT and E2E_ADMIN_JWT");
    Response login = given()
        .header("Authorization", "Bearer " + employeeJwt)
        .post(baseUrl + "/api/login")
        .then()
        .statusCode(200)
        .extract()
        .response();

    String today = login.jsonPath().getString("todayDate");
    List<Map<String, String>> apartments = login.jsonPath().getList("today");
    assertNotNull(apartments);
    assertFalse(apartments.isEmpty(), "the employee has no apartment for " + today);
    String apartmentId = apartments.get(0).get("apartmentId");
    String apartmentName = apartments.get(0).get("name");

    given()
        .contentType(ContentType.JSON)
        .header("Authorization", "Bearer " + employeeJwt)
        .body(Map.of("apartmentId", apartmentId, "date", today))
        .post(baseUrl + "/api/cleans")
        .then()
        .statusCode(202);

    // The employee is not an admin: the notifications API refuses them.
    given().header("Authorization", "Bearer " + employeeJwt)
        .get(baseUrl + "/api/notifications/latest").then().statusCode(403);

    long deadline = System.nanoTime() + Duration.ofSeconds(120).toNanos();
    while (System.nanoTime() < deadline) {
      Response latest = given().header("Authorization", "Bearer " + adminJwt)
          .get(baseUrl + "/api/notifications/latest");
      if (latest.statusCode() == 200
          && latest.jsonPath().getList("apartmentName", String.class).contains(apartmentName)) {
        return;
      }
      Thread.sleep(2000);
    }
    throw new AssertionError("No owner notification for " + apartmentName + " within 120 seconds");
  }

  @Test
  void apiRefusesCallsWithoutAJwt() {
    // Runs whenever the stack is up; needs no tokens.
    assumeFalse("false".equals(env("E2E_STACK_UP", "false")) && employeeJwt.isBlank(),
        "Set E2E_STACK_UP=true to run against a live stack");
    for (String path : List.of("/api/login", "/api/cleans")) {
      int status = given().post(baseUrl + path).statusCode();
      if (status != 401 && status != 503) throw new AssertionError(path + " answered " + status);
    }
  }

  private static String env(String name, String fallback) {
    String value = System.getenv(name);
    return value == null || value.isBlank() ? fallback : value;
  }
}
