package com.stockmarket.analyticsservice;

import static org.assertj.core.api.Assertions.assertThat;

import com.stockmarket.analyticsservice.integration.ConsumerCursors;
import com.stockmarket.analyticsservice.integration.EventFeedPoller;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Order/Market → Analytics por consulta: un servidor HTTP simulado responde con los contratos reales de User
 * (token de servicio), Order ({@code GET /internal/v1/events}) y Market ({@code GET /internal/v1/market/events}).
 */
class EventFeedPollerTest extends IntegrationTestSupport {

    static final List<String> orderFeed = new CopyOnWriteArrayList<>();
    static final List<String> marketFeed = new CopyOnWriteArrayList<>();
    static final List<String> requests = new CopyOnWriteArrayList<>();
    static final Map<String, String> authorization = new ConcurrentHashMap<>();
    static final HttpServer stub = start();

    static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String query = exchange.getRequestURI().getRawQuery();
                exchange.getRequestBody().readAllBytes();
                requests.add(path + (query == null ? "" : "?" + query));
                String auth = exchange.getRequestHeaders().getFirst("Authorization");
                if (auth != null) {
                    authorization.put(path, auth);
                }
                String body;
                if (path.equals("/api/v1/auth/service-token")) {
                    body = "{\"access_token\":\"analytics-token\",\"token_type\":\"Bearer\",\"expires_in\":900,"
                            + "\"scope\":\"orders:events:read market:events:read\"}";
                } else if (path.equals("/internal/v1/events")) {
                    body = "[" + page(orderFeed, query) + "]"; // Order: lista
                } else if (path.equals("/internal/v1/market/events")) {
                    body = "{\"events\":[" + page(marketFeed, query) + "],\"nextAfter\":0}"; // Market: objeto
                } else {
                    body = "{}";
                }
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    static String page(List<String> feed, String query) {
        long after = Long.parseLong(param(query, "after"));
        int limit = Integer.parseInt(param(query, "limit"));
        return feed.stream().filter(e -> sequenceOf(e) > after).limit(limit).collect(Collectors.joining(","));
    }

    static String param(String query, String name) {
        Matcher m = Pattern.compile("(?:^|&)" + name + "=([^&]*)").matcher(query);
        return m.find() ? m.group(1) : null;
    }

    static long sequenceOf(String event) {
        Matcher m = Pattern.compile("\"sequence\":(\\d+)").matcher(event);
        m.find();
        return Long.parseLong(m.group(1));
    }

    @DynamicPropertySource
    static void feeds(DynamicPropertyRegistry registry) {
        String url = "http://127.0.0.1:" + stub.getAddress().getPort();
        registry.add("app.integration.poll-enabled", () -> "false"); // la prueba llama a pollOnce()
        registry.add("app.integration.batch-size", () -> "2");
        registry.add("app.integration.auth.base-url", () -> url);
        registry.add("app.integration.auth.client-secret", () -> "test-analytics-secret");
        registry.add("app.integration.order.base-url", () -> url);
        registry.add("app.integration.market.base-url", () -> url);
    }

    @AfterAll
    static void stop() {
        stub.stop(0);
    }

    @Autowired
    EventFeedPoller poller;

    @Autowired
    ConsumerCursors cursors;

    @BeforeEach
    void resetFeeds() {
        jdbc.update("DELETE FROM consumer_cursors");
        orderFeed.clear();
        marketFeed.clear();
        requests.clear();
        authorization.clear();
    }

    /** Elemento tal como lo publica Order en su outbox. */
    static String orderEvent(long sequence, String type, String orderId, String status, String executionPrice) {
        return """
                {"sequence":%d,"eventId":"%s","type":"%s","timestamp":"2026-12-14T15:00:01.223456Z",
                 "data":{"orderId":"%s","userId":"%s","side":"BUY","symbol":"AAPL","quantity":2,
                         "estimatedAmount":170,"status":"%s","orderType":"LIMIT","limitPrice":90%s}}
                """.formatted(sequence, UUID.randomUUID(), type, orderId, ANA, status,
                executionPrice == null ? "" : ",\"executionPrice\":" + executionPrice);
    }

    /** Elemento tal como lo publica Market en su feed. */
    static String alertEvent(long sequence) {
        return """
                {"sequence":%d,"eventId":"%s","eventType":"PRICE_ALERT_TRIGGERED",
                 "occurredAt":"2026-12-14T09:00:00-06:00",
                 "data":{"alertId":"%s","userId":"%s","symbol":"MSFT","currentPrice":151.20,"targetPrice":150.00,
                         "condition":"ABOVE","timestamp":"2026-12-14T09:00:00-06:00"}}
                """.formatted(sequence, UUID.randomUUID(), UUID.randomUUID(), BRUNO);
    }

    @Test
    void executedOrdersFromOrderBecomeTradesAndNotifications() {
        String orderId = UUID.randomUUID().toString();
        orderFeed.add(orderEvent(1, "OrderPending", orderId, "PENDING", null));
        orderFeed.add(orderEvent(2, "OrderExecuted", orderId, "EXECUTED", "85.00"));
        orderFeed.add(orderEvent(3, "OrderCancelled", UUID.randomUUID().toString(), "CANCELLED", null));

        assertThat(poller.pollOnce()).isEqualTo(1);

        Map<String, Object> trade = jdbc.queryForMap("SELECT * FROM trade_events");
        assertThat(trade.get("order_id")).isEqualTo(orderId);
        assertThat(trade.get("user_id")).isEqualTo(ANA);
        assertThat(trade.get("quantity")).isEqualTo(2L);
        assertThat(new java.math.BigDecimal(trade.get("execution_price").toString())).isEqualByComparingTo("85");
        assertThat(jdbc.queryForObject("SELECT type FROM notifications WHERE user_id = ?", String.class, ANA))
                .isEqualTo("ORDER_EXECUTED");
        assertThat(cursors.get(EventFeedPoller.ORDER_SOURCE)).isEqualTo(3);
        assertThat(authorization.get("/internal/v1/events")).isEqualTo("Bearer analytics-token");
    }

    @Test
    void priceAlertsFromMarketBecomeNotifications() {
        marketFeed.add(alertEvent(7));

        assertThat(poller.pollOnce()).isEqualTo(1);

        assertThat(jdbc.queryForObject("SELECT type FROM notifications WHERE user_id = ?", String.class, BRUNO))
                .isEqualTo("PRICE_ALERT");
        assertThat(cursors.get(EventFeedPoller.MARKET_SOURCE)).isEqualTo(7);
        assertThat(requests).anyMatch(r -> r.startsWith("/internal/v1/market/events?")
                && r.contains("type=PRICE_ALERT_TRIGGERED"));
    }

    @Test
    void cursorPaginationAndRedeliveryAreSafe() {
        for (int i = 1; i <= 5; i++) {
            orderFeed.add(orderEvent(i, "OrderExecuted", UUID.randomUUID().toString(), "EXECUTED", "10.00"));
        }
        assertThat(poller.pollOnce()).isEqualTo(5); // batch-size 2: páginas after=0,2,4
        assertThat(requests.stream().filter(r -> r.startsWith("/internal/v1/events?")).map(r -> param(
                r.substring(r.indexOf('?') + 1), "after"))).containsExactly("0", "2", "4");

        // Como si Analytics se cayera antes de guardar el cursor: relee todo y no duplica nada.
        cursors.save(EventFeedPoller.ORDER_SOURCE, 0);
        poller.pollOnce();
        assertThat(count("trade_events")).isEqualTo(5);
        assertThat(count("notifications")).isEqualTo(5);
    }

    @Test
    void anEventThatBreaksTheContractIsSkippedWithoutBlockingTheFeed() {
        String broken = orderEvent(1, "OrderExecuted", UUID.randomUUID().toString(), "EXECUTED", null); // sin precio
        orderFeed.add(broken);
        orderFeed.add(orderEvent(2, "OrderExecuted", UUID.randomUUID().toString(), "EXECUTED", "20.00"));

        assertThat(poller.pollOnce()).isEqualTo(1);
        assertThat(count("trade_events")).isEqualTo(1);
        assertThat(cursors.get(EventFeedPoller.ORDER_SOURCE)).isEqualTo(2);
    }
}
