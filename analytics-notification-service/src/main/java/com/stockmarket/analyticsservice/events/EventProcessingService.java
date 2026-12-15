package com.stockmarket.analyticsservice.events;

import com.stockmarket.analyticsservice.analytics.TradeEventRepository;
import com.stockmarket.analyticsservice.notification.NotificationFactory;
import com.stockmarket.analyticsservice.notification.NotificationRepository;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Consume los eventos de Order y Market. Todo ocurre en UNA transacción:
 * <ol>
 *   <li>Se valida el contrato antes de tocar la base (400 sin efectos).</li>
 *   <li>Se registra el {@code eventId}. Si ya existía, el evento se ignora ({@link EventOutcome#DUPLICATE_EVENT}).</li>
 *   <li>Orden ejecutada: se guarda la operación (una vez por {@code orderId}) y su notificación.</li>
 *   <li>Alerta de precio: se guarda la notificación.</li>
 * </ol>
 * Si algo falla a mitad (por ejemplo, la base de datos), se revierte todo, el {@code eventId} no queda marcado y el
 * productor puede reintentar: nunca queda una operación sin su notificación ni un evento marcado sin aplicar.
 */
@Service
public class EventProcessingService {

    private static final Logger log = LoggerFactory.getLogger(EventProcessingService.class);

    private final ProcessedEventRepository processedEvents;
    private final TradeEventRepository trades;
    private final NotificationRepository notifications;
    private final NotificationFactory notificationFactory;

    public EventProcessingService(ProcessedEventRepository processedEvents, TradeEventRepository trades,
                                  NotificationRepository notifications, NotificationFactory notificationFactory) {
        this.processedEvents = processedEvents;
        this.trades = trades;
        this.notifications = notifications;
        this.notificationFactory = notificationFactory;
    }

    @Transactional
    public EventAck process(EventEnvelope envelope) {
        EventType type = EventPayloads.validateEnvelope(envelope);
        String eventId = envelope.eventId().trim();

        // Validación completa del payload ANTES de escribir nada.
        EventPayloads.OrderEvent order = null;
        PriceAlert alert = null;
        if (type.isOrderEvent()) {
            order = EventPayloads.toOrderEvent(envelope.payload(), envelope.occurredAt());
        } else {
            alert = EventPayloads.toPriceAlert(envelope.payload());
        }

        if (!processedEvents.insertIfAbsent(eventId, type, envelope.occurredAt())) {
            log.info("Evento duplicado ignorado: {}", eventId);
            return new EventAck(eventId, type.name(), EventOutcome.DUPLICATE_EVENT, null);
        }

        if (alert != null) {
            UUID notificationId = notifications.insert(notificationFactory.priceAlert(eventId, alert));
            log.info("Alerta de precio {} notificada al usuario {}", alert.symbol(), alert.userId());
            return new EventAck(eventId, type.name(), EventOutcome.PROCESSED, notificationId);
        }

        if (!order.isExecuted()) {
            processedEvents.updateOutcome(eventId, EventOutcome.IGNORED);
            return new EventAck(eventId, type.name(), EventOutcome.IGNORED, null);
        }

        if (!trades.insertIfOrderAbsent(eventId, order.executedTrade())) {
            log.info("Orden {} ya contabilizada; evento {} ignorado", order.orderId(), eventId);
            processedEvents.updateOutcome(eventId, EventOutcome.DUPLICATE_ORDER);
            return new EventAck(eventId, type.name(), EventOutcome.DUPLICATE_ORDER, null);
        }

        UUID notificationId = notifications.insert(notificationFactory.orderExecuted(eventId, order.executedTrade()));
        log.info("Orden {} registrada y notificada", order.orderId());
        return new EventAck(eventId, type.name(), EventOutcome.PROCESSED, notificationId);
    }
}
