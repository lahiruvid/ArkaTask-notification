package com.arkatasks.clean;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** A tiny local stand-in for PostgREST: canned answers per RPC path, every call recorded. */
final class FakePostgrest implements AutoCloseable {
  record Call(String path, String authorization, String body) {}

  final Map<String, String> replies = new ConcurrentHashMap<>();
  final Map<String, Integer> statuses = new ConcurrentHashMap<>();
  final List<Call> calls = new ArrayList<>();
  final HttpServer server;

  FakePostgrest() throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext("/", exchange -> {
      String path = exchange.getRequestURI().getPath();
      synchronized (calls) {
        calls.add(new Call(path, exchange.getRequestHeaders().getFirst("Authorization"),
            new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
      }
      byte[] reply = replies.getOrDefault(path, "null").getBytes(StandardCharsets.UTF_8);
      exchange.sendResponseHeaders(statuses.getOrDefault(path, 200), reply.length);
      exchange.getResponseBody().write(reply);
      exchange.close();
    });
    server.start();
  }

  SupabaseRpc rpc() {
    SupabaseSettings settings = new SupabaseSettings("https://abcdefghijklmnopqrst.supabase.co", "sb_publishable_x");
    return new SupabaseRpc(settings, "http://127.0.0.1:" + server.getAddress().getPort(),
        SupabaseRpc.defaultClient(), TestTokens.JSON, Duration.ofSeconds(5));
  }

  List<Call> callsTo(String fn) {
    synchronized (calls) {
      return calls.stream().filter(c -> c.path().endsWith("/" + fn)).toList();
    }
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
