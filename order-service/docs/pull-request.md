## Estudiante 3: órdenes limitadas y cancelación

- Añade `order-service/` con Java 21 y Spring Boot 3.5.6, consistente con el módulo existente.
- LIMIT BUY/SELL, evaluación por cotización, PENDING/EXECUTED/CANCELLED y cancelación idempotente.
- Compatibilidad básica con MARKET usando precios simulados recientes.
- Propiedad basada en `user_id` del JWT, scopes para operaciones internas y validación de datos.
- Deduplicación de solicitudes/eventos, transacciones, reservas simuladas y outbox persistente.
- README, contratos propuestos, decisión arquitectónica, demo HTTP y evidencia.

## Verificación

- `./mvnw verify`: 42 pruebas, sin fallos ni omitidas.
- `python3 scripts/demo.py`: 13 comprobaciones HTTP correctas contra el JAR en ejecución.
- No se modifica ningún archivo de `user-service/`.

## Revisar antes de integrar al equipo

Wallet/Portfolio son mocks explícitos, no los módulos de otros estudiantes. No hay adaptadores remotos ni entrega automática al broker. Fuera de local/test las operaciones financieras fallan con 503 hasta acordar e implementar esos contratos. Falta la prueba grupal con Market/Wallet/Portfolio y ejecutar el Compose PostgreSQL 16 en un entorno con Docker.

El Order Service intermedio no estaba en este repositorio al desarrollar la contribución. Si el equipo lo tiene en otro lugar, adaptar estos cambios a esa base en vez de mantener servicios duplicados. Los contratos/scopes de `order-service/docs/contracts.md` son propuestas para revisión, no acuerdos asumidos.
