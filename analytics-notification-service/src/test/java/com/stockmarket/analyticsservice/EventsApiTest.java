package com.stockmarket.analyticsservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.stockmarket.analyticsservice.events.EventEnvelope;
import com.stockmarket.analyticsservice.events.EventOutcome;
import com.stockmarket.analyticsservice.events.EventProcessingService;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

/** POST /internal/v1/events: permisos, contrato, idempotencia por eventId y por orderId. */
class EventsApiTest extends IntegrationTestSupport {

    @Autowired
    EventProcessingService eventService;

    @Test
    void withoutTokenIsRejected() throws Exception {
        mvc.perform(post("/internal/v1/events").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(executedOrder("e-1", "o-1", ANA))))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertThat(count("processed_events")).isZero();
    }

    @Test
    void userTokenWithoutScopeIsForbidden() throws Exception {
        publish(TestJwks.userToken(ANA), executedOrder("e-1", "o-1", ANA))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        assertThat(count("processed_events")).isZero();
    }

    @Test
    void executedOrderIsRecordedAndNotified() throws Exception {
        publish(executedOrder("e-1", "o-1", ANA))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.eventId").value("e-1"))
                .andExpect(jsonPath("$.outcome").value("PROCESSED"))
                .andExpect(jsonPath("$.notificationId").value(notNullValue()));

        assertThat(count("trade_events")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT message FROM notifications WHERE user_id = ?", String.class, ANA))
                .isEqualTo("Tu orden de compra de 4 TSLA se ejecutó a 250.00 (total 1000.00). Orden o-1.");
    }

    @Test
    void duplicateEventIdIsIgnored() throws Exception {
        publish(executedOrder("e-1", "o-1", ANA)).andExpect(status().isAccepted());

        publish(executedOrder("e-1", "o-1", ANA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("DUPLICATE_EVENT"));

        assertThat(count("trade_events")).isEqualTo(1);
        assertThat(count("notifications")).isEqualTo(1);
    }

    @Test
    void sameOrderWithAnotherEventIdIsCountedOnlyOnce() throws Exception {
        publish(executedOrder("e-1", "o-1", ANA)).andExpect(status().isAccepted());

        publish(executedOrder("e-2", "o-1", ANA))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.outcome").value("DUPLICATE_ORDER"));

        assertThat(count("trade_events")).isEqualTo(1);
        assertThat(count("notifications")).isEqualTo(1);
    }

    @Test
    void concurrentDeliveriesOfTheSameEventApplyItOnce() throws Exception {
        EventEnvelope envelope = mapper.convertValue(executedOrder("e-c", "o-c", ANA), EventEnvelope.class);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            Callable<EventOutcome> call = () -> eventService.process(envelope).outcome();
            List<Future<EventOutcome>> results = pool.invokeAll(Collections.nCopies(8, call));
            int processed = 0;
            for (Future<EventOutcome> r : results) {
                if (r.get() == EventOutcome.PROCESSED) {
                    processed++;
                } else {
                    assertThat(r.get()).isEqualTo(EventOutcome.DUPLICATE_EVENT);
                }
            }
            assertThat(processed).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
        assertThat(count("trade_events")).isEqualTo(1);
        assertThat(count("notifications")).isEqualTo(1);
    }

    @Test
    void pendingOrCancelledOrderIsIgnoredWithoutEffects() throws Exception {
        publish(orderEvent("e-1", "o-1", ANA, "AAPL", "BUY", 1, "1", "PENDING", "2026-11-20T15:00:00Z"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.outcome").value("IGNORED"));
        publish(orderEvent("e-2", "o-1", ANA, "AAPL", "BUY", 1, "1", "CANCELLED", "2026-11-20T15:00:00Z"))
                .andExpect(jsonPath("$.outcome").value("IGNORED"));

        assertThat(count("trade_events")).isZero();
        assertThat(count("notifications")).isZero();
        assertThat(count("processed_events")).isEqualTo(2);
    }

    @Test
    void priceAlertCreatesNotification() throws Exception {
        publish(priceAlert("e-a", BRUNO))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.outcome").value("PROCESSED"));

        assertThat(jdbc.queryForObject("SELECT message FROM notifications WHERE user_id = ?", String.class, BRUNO))
                .isEqualTo("AAPL alcanzó 151.20 (precio objetivo 150.00).");
    }

    @Test
    void invalidPayloadReturns400WithAllErrorsAndStoresNothing() throws Exception {
        publish(orderEvent("e-1", "o-1", ANA, "AAPL", "HOLD", -3, "abc", "EXECUTED", "2026-11-20T15:00:00Z"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("payload.side")))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("payload.quantity")))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("payload.executionPrice")));

        assertThat(count("processed_events")).isZero();
    }

    @Test
    void unknownEventTypeAndMissingEnvelopeFieldsAreRejected() throws Exception {
        publish(Map.of("eventId", "e-1", "eventType", "ORDER_DELETED", "payload", Map.of()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("eventType")))
                .andExpect(jsonPath("$.errors[*].field").value(hasItem("occurredAt")));
    }

    @Test
    void malformedJsonIsRejected() throws Exception {
        mvc.perform(post("/internal/v1/events")
                        .header("Authorization", "Bearer " + TestJwks.serviceToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("BAD_REQUEST"));
    }
}
