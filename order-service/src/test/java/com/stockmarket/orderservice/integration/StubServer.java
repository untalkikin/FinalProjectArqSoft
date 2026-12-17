package com.stockmarket.orderservice.integration;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/**
 * SOLO PRUEBAS. Servidor HTTP real (JDK) que responde como User/Wallet/Portfolio/Market según la ruta, para probar
 * los clientes HTTP de Order sin levantar los otros servicios. Registra cada petición recibida.
 */
final class StubServer implements AutoCloseable {
  record Request(
      String method, String path, String query, String authorization, String correlationId, String body) {}

  record Reply(int status, String body) {
    static Reply json(int status, String body) {
      return new Reply(status, body);
    }

    static Reply problem(int status, String code, String detail) {
      return new Reply(
          status, "{\"status\":%d,\"code\":\"%s\",\"detail\":\"%s\"}".formatted(status, code, detail));
    }
  }

  private final HttpServer server;
  final List<Request> requests = new CopyOnWriteArrayList<>();
  private final Map<String, Function<Request, Reply>> routes = new ConcurrentHashMap<>();

  StubServer() {
    try {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
    server.createContext("/", this::handle);
    server.start();
  }

  String url() {
    return "http://127.0.0.1:" + server.getAddress().getPort();
  }

  /** Registra la respuesta de {@code METHOD path} (ruta exacta, sin query). */
  StubServer on(String method, String path, Function<Request, Reply> handler) {
    routes.put(method + " " + path, handler);
    return this;
  }

  void reset() {
    requests.clear();
    routes.clear();
  }

  List<Request> to(String path) {
    return requests.stream().filter(r -> r.path().equals(path)).toList();
  }

  private void handle(HttpExchange exchange) throws IOException {
    String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    var headers = exchange.getRequestHeaders();
    Request request =
        new Request(
            exchange.getRequestMethod(),
            exchange.getRequestURI().getPath(),
            exchange.getRequestURI().getRawQuery(),
            headers.getFirst("Authorization"),
            headers.getFirst("X-Correlation-ID"),
            body);
    requests.add(request);
    var handler = routes.get(request.method() + " " + request.path());
    // Ruta no prevista: 500, para que la prueba falle de forma visible (no como un rechazo de negocio).
    Reply reply = handler == null ? Reply.problem(500, "NO_ROUTE", request.path()) : handler.apply(request);
    byte[] bytes = reply.body() == null ? new byte[0] : reply.body().getBytes(StandardCharsets.UTF_8);
    exchange.getResponseHeaders().set("Content-Type", "application/json");
    exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
    if (bytes.length > 0) exchange.getResponseBody().write(bytes);
    exchange.close();
  }

  @Override
  public void close() {
    server.stop(0);
  }
}
