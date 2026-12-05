package com.arkatasks.notify;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;

/**
 * Runs before every /api/* handler: no valid Supabase JWT (from Google sign-in), no API.
 * The verified token is passed on as a request attribute. CORS preflights are answered by Nginx
 * and never reach here; any that do are let through without data.
 */
public class JwtFilter implements Filter {
  public static final String ATTRIBUTE = "arkatasks.jwt";

  private final JwtVerifier verifier;
  private final ObjectMapper json;

  public JwtFilter(JwtVerifier verifier, ObjectMapper json) {
    this.verifier = verifier;
    this.json = json;
  }

  @Override
  public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
      throws IOException, ServletException {
    HttpServletRequest request = (HttpServletRequest) req;
    HttpServletResponse response = (HttpServletResponse) res;
    if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
      response.setStatus(204);
      return;
    }
    try {
      request.setAttribute(ATTRIBUTE, verifier.verify(request.getHeader("Authorization")));
    } catch (ApiException ex) {
      response.setStatus(ex.status());
      response.setContentType("application/json");
      response.setHeader("Cache-Control", "no-store");
      if (ex.status() == 401) response.setHeader("WWW-Authenticate", "Bearer");
      json.writeValue(response.getOutputStream(), Map.of("error", ex.getMessage()));
      return;
    }
    chain.doFilter(request, response);
  }
}
