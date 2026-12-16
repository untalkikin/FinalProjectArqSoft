# Decisión: motor transaccional con puertos y outbox

## Contexto

El repositorio base contiene User Service, pero no el Order Service intermedio, Market, Wallet ni Portfolio. El alcance individual exige una mejora pequeña demostrable con mocks; no una plataforma bursátil de producción. Se conserva Java 21/Spring Boot 3.5.6 y PostgreSQL, sin cambiar User Service ni su contrato de identidad.

## Decisión

1. **Dominio de órdenes:** LIMIT/MARKET, BUY/SELL y estados PENDING/EXECUTED/CANCELLED. `BigDecimal` y `NUMERIC(24,6)` para precios/importes; cantidad entera.
2. **Propiedad:** el usuario se obtiene del JWT validado, claim `user_id`. Las consultas y cancelaciones filtran por dueño y responden 404 para órdenes ajenas, sin revelar su existencia.
3. **Transacción:** cada comando bloquea la fila `engine_lock` con `SELECT … FOR UPDATE`. Reserva, transición, movimientos simulados, proyección y eventos se confirman o revierten juntos. Esto funciona entre procesos; no depende de un `synchronized` de JVM.
4. **Idempotencia:** unicidad de `(user_id,idempotency_key)`; cotizaciones deduplicadas por `eventId` y contenido. Cancelación repetida no libera dos veces; orden terminal no se ejecuta de nuevo. Las reservas y movimientos simulados tienen su propia unicidad por orden/operación.
5. **Puerto `TradingGateway`:** implementación local JDBC para Wallet/Portfolio de prueba, y una implementación que falla de forma explícita fuera de local/test. No hay falsa integración financiera.
6. **Outbox:** `OrderPending`, `OrderExecuted` y `OrderCancelled` se guardan en la misma transacción que el estado. Un consumidor autorizado pagina por `sequence`, guarda su cursor y deduplica por `eventId`. Este PR no publica a un broker ni entrega notificaciones reales.

## Consecuencias y límites

El bloqueo global sacrifica throughput, pero mantiene un razonamiento y pruebas sencillos para este alcance académico. No se presenta como motor bursátil de alta frecuencia. Una evolución puede bloquear por símbolo/orden y respetar un orden de locks; necesitaría nuevas pruebas de carreras y deadlocks.

Wallet/Portfolio de demo comparten la base **solo como mocks**. No deben copiarse a los servicios reales ni acceder a las bases de otros módulos. La implementación no se llama distribuida ni ofrece exactly-once de extremo a extremo: garantiza una sola transición local y usa eventos at-least-once con deduplicación en consumidores.

**Un rollback SQL no deshace una petición HTTP remota.** Antes de sustituir el gateway local, el equipo debe acordar una saga/intenciones durables, comandos idempotentes para reserva/liberación/liquidación, reintentos y reconciliación. No marcar EXECUTED hasta confirmar el débito correspondiente; si falla Portfolio, reintentar su evento sin cobrar otra vez. Un fallo o estado incierto debe quedar visible y no aparentar una operación completa.

El estado público requiere tres valores, pero la saga futura puede necesitar fases internas; no agregarlas ni inventar los contratos sin coordinación. Fuera de la demo se devuelve 503 hasta resolver esa integración.

No se implementan matching de libro de órdenes, comisiones, divisas, acciones fraccionarias, precios reales, modificación de órdenes, UI, scheduler de cotizaciones ni el servicio de Wallet/Portfolio de otros estudiantes.
