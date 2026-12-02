package com.arkatasks.app;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

/**
 * The Supabase functions the app uses (supabase/schema.sql). User calls pass the employee's
 * own JWT, so Supabase applies the allowlist; relay calls use the relay token. No service_role.
 */
public interface SupabaseApi {
  /** One row of public.access_allowlist for the signed-in Google email. */
  record Access(String email, String role, String employeeId) {
    public boolean admin() {
      return "admin".equals(role);
    }
  }

  /** One PENDING clean tap. */
  record OutboxRow(String apartmentId, LocalDate date, String employeeId, String employeeName,
      String employeePhone, String apartmentName, String cleanTime, String createdAt) {
    public String key() {
      return apartmentId + "|" + date + "|" + employeeId;
    }
  }

  Optional<Access> myAccess(String userJwt);

  /** employee_home(): null JSON when the caller is not an active employee on the allowlist. */
  JsonNode employeeHome(String userJwt, LocalDate today, LocalDate tomorrow);

  /** clean_details(): null JSON when the apartment is not the caller's on that date. */
  JsonNode cleanDetails(String userJwt, String apartmentId, LocalDate date);

  /** @return "accepted" or "already-recorded" */
  String outboxStore(JsonNode details, String cleanTime);

  List<OutboxRow> outboxPending(int limit);

  boolean outboxMarkRelayed(OutboxRow row);
}
