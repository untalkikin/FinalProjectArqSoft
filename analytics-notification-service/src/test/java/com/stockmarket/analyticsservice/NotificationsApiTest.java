package com.stockmarket.analyticsservice;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.ResultActions;

/** Cada usuario ve y marca solo sus notificaciones; el userId sale del JWT. */
class NotificationsApiTest extends IntegrationTestSupport {

    private ResultActions list(String token, String query) throws Exception {
        return mvc.perform(get("/api/v1/notifications" + query).header("Authorization", "Bearer " + token));
    }

    private ResultActions markRead(String token, String id) throws Exception {
        return mvc.perform(patch("/api/v1/notifications/" + id + "/read").header("Authorization", "Bearer " + token));
    }

    private String notificationIdOf(String eventId) throws Exception {
        return json(publish(executedOrder(eventId, "o-" + eventId, ANA))).get("notificationId").asText();
    }

    @Test
    void userSeesOnlyOwnNotificationsNewestFirst() throws Exception {
        publish(executedOrder("e-1", "o-1", ANA));
        publish(priceAlert("e-2", ANA));
        publish(priceAlert("e-3", BRUNO));

        list(TestJwks.userToken(ANA), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(ANA.toString()))
                .andExpect(jsonPath("$.unreadCount").value(2))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].type").value("PRICE_ALERT"))
                .andExpect(jsonPath("$.items[1].type").value("ORDER_EXECUTED"))
                .andExpect(jsonPath("$.items[1].read").value(false));

        list(TestJwks.userToken(BRUNO), "")
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].sourceEventId").value("e-3"));
    }

    @Test
    void markReadIsIdempotentAndUpdatesUnreadCount() throws Exception {
        String id = notificationIdOf("e-1");

        markRead(TestJwks.userToken(ANA), id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.read").value(true));
        markRead(TestJwks.userToken(ANA), id).andExpect(status().isOk());

        list(TestJwks.userToken(ANA), "?unreadOnly=true")
                .andExpect(jsonPath("$.unreadCount").value(0))
                .andExpect(jsonPath("$.items.length()").value(0));
    }

    @Test
    void anotherUsersNotificationLooksNotFound() throws Exception {
        String id = notificationIdOf("e-1");

        markRead(TestJwks.userToken(BRUNO), id)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOTIFICATION_NOT_FOUND"));
        markRead(TestJwks.userToken(ANA), UUID.randomUUID().toString())
                .andExpect(status().isNotFound());
    }

    @Test
    void withoutTokenIsRejected() throws Exception {
        mvc.perform(get("/api/v1/notifications"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void tokenThatDoesNotIdentifyAUserIsRejected() throws Exception {
        // Token de servicio: válido, pero sin user_id y con un 'sub' que no es UUID.
        list(TestJwks.serviceToken(), "")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("USER_ID_MISSING"));
        // user_id que no es UUID: el token se rechaza en la validación del JWT.
        list(TestJwks.sign(TestJwks.claims("auth|x").claim("user_id", "ana")), "")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void invalidLimitReturns400() throws Exception {
        list(TestJwks.userToken(ANA), "?limit=0")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }
}
