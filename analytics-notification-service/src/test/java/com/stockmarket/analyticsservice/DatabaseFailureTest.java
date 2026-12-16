package com.stockmarket.analyticsservice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.stockmarket.analyticsservice.notification.NotificationRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Escenario "servicio externo no disponible": la base de datos falla a mitad del procesamiento (después de
 * registrar el evento y la operación). Se informa el error, no se confirma nada y el reintento funciona.
 */
class DatabaseFailureTest extends IntegrationTestSupport {

    @MockitoSpyBean
    NotificationRepository notifications;

    @Test
    void failureInTheMiddleRollsBackEverythingAndRetrySucceeds() throws Exception {
        doThrow(new DataAccessResourceFailureException("conexión perdida")).when(notifications).insert(any());

        publish(executedOrder("e-1", "o-1", ANA))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("PROCESSING_FAILED"));

        // Nada a medias: ni el eventId marcado, ni la operación sin su notificación.
        assertThat(count("processed_events")).isZero();
        assertThat(count("trade_events")).isZero();
        assertThat(count("notifications")).isZero();

        doCallRealMethod().when(notifications).insert(any());
        publish(executedOrder("e-1", "o-1", ANA))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.outcome").value("PROCESSED"));
        assertThat(count("trade_events")).isEqualTo(1);
        assertThat(count("notifications")).isEqualTo(1);
    }
}
