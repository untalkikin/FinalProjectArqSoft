package com.stockmarket.orderservice;

import com.stockmarket.orderservice.Models.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.net.URI;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
public class OrderController {
  private final OrderEngine engine;
  private final OrderSaga saga;
  private final String userClaim;

  public OrderController(
      OrderEngine engine,
      OrderSaga saga,
      @Value("${app.jwt.user-id-claim:user_id}") String userClaim) {
    this.engine = engine;
    this.saga = saga;
    this.userClaim = userClaim;
  }

  UUID user(Jwt jwt) {
    try {
      return UUID.fromString(jwt.getClaimAsString(userClaim));
    } catch (RuntimeException ex) {
      throw new ApiException(
          HttpStatus.UNAUTHORIZED,
          "USER_ID_REQUIRED",
          "El token debe incluir user_id válido; no se usa sub como UUID.");
    }
  }

  @PostMapping("/api/v1/orders")
  ResponseEntity<Order> create(
      @AuthenticationPrincipal Jwt jwt,
      @RequestHeader(name = "Idempotency-Key", required = false) String key,
      @Valid @RequestBody CreateOrder body) {
    Created result = saga.create(user(jwt), key, body);
    return ResponseEntity.status(result.replayed() ? 200 : 201)
        .location(URI.create("/api/v1/orders/" + result.order().id()))
        .header("Idempotency-Replayed", Boolean.toString(result.replayed()))
        .body(result.order());
  }

  @GetMapping("/api/v1/orders")
  List<Order> list(
      @AuthenticationPrincipal Jwt jwt,
      @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit,
      @RequestParam(defaultValue = "0") @Min(0) int offset) {
    return engine.list(user(jwt), limit, offset);
  }

  @GetMapping("/api/v1/orders/{id}")
  Order get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return engine.owned(id, user(jwt));
  }

  @PostMapping("/api/v1/orders/{id}/cancel")
  Order cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
    return saga.cancel(id, user(jwt));
  }

  @PostMapping("/internal/v1/quotes")
  QuoteResult quote(@Valid @RequestBody QuoteEvent body) {
    return saga.onQuote(body);
  }

  @GetMapping("/internal/v1/events")
  List<Map<String, Object>> events(
      @RequestParam(defaultValue = "0") @Min(0) long after,
      @RequestParam(defaultValue = "50") @Min(1) @Max(100) int limit) {
    return engine.events(after, limit);
  }
}
