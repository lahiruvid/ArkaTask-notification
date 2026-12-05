package com.arkatasks.notify;

/** An error the API returns as {"error": message} with this HTTP status. Never contains a token. */
public class ApiException extends RuntimeException {
  private final int status;

  public ApiException(int status, String message) {
    super(message);
    this.status = status;
  }

  public int status() {
    return status;
  }

  public static ApiException unauthorized() {
    return new ApiException(401, "Sign in with Google first.");
  }

  public static ApiException forbidden(String message) {
    return new ApiException(403, message);
  }

  public static ApiException badRequest(String message) {
    return new ApiException(400, message);
  }

  public static ApiException unavailable(String message) {
    return new ApiException(503, message);
  }
}
