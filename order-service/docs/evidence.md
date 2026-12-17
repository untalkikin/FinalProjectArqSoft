# Evidencia de ejecución individual

> **Histórico.** Este registro corresponde a la versión individual con Wallet/Portfolio simulados (y `scripts/demo.py`),
> ya reemplazada por la integración real. La versión actual se prueba con `./mvnw verify` (49 pruebas) y con
> `scripts/e2e.py` en la raíz del repositorio, contra los 6 servicios.

Ejecución real del módulo el **14 de diciembre de 2026**, con JDK 21 y Spring Boot 3.5.6. Datos ficticios exclusivamente. No es evidencia de integración con los servicios remotos del equipo.

## Pruebas automatizadas

`./mvnw verify`: **42 pruebas, 0 fallos, 0 errores, 0 omitidas**.

- 24 del motor: BUY/SELL, reserva/liberación, mejores precios, cancelación, sobregiro/sobreventa, replay, MARKET, aislamiento, eventos viejos/duplicados, fallos y carreras entre comandos.
- 13 de API con MockMvc, incluyendo un flujo con JWT realmente firmado/validado, permisos, cancelación, validación y propiedad.
- 5 de seguridad/configuración: issuer, audiencia, expiración, identidad, HS256 solo local y dependencia no integrada.

## Demo HTTP contra el JAR arrancado

Comando usado con puerto alternativo de prueba:

```bash
python3 scripts/demo.py --base-url http://127.0.0.1:18083
```

Resultado observado: `PASS`, 13 comprobaciones correctas. Símbolo aislado `DEMOD9DD1F`.

| Paso | Resultado real |
|---|---|
| Precio 100, compra de 2 a límite 90 | PENDING, reserva 180 |
| Repetir solicitud | Mismo orderId, sin segunda reserva |
| Cambiar a precio 85 | EXECUTED, cargo 170 |
| Repetir evento | duplicate=true, cero nuevas ejecuciones |
| Portfolio de demo | Dos acciones del símbolo |
| Crear otra compra a límite 80 y cancelar | CANCELLED |
| Repetir cancelación | Sin segunda liberación |
| Wallet inicial | Disponible 10000, reservado 0 |
| Wallet final | Disponible 9830, reservado 0 |
| Sin JWT / scope insuficiente / orden ajena | 401 / 403 / 404 |

Orden ejecutada: `76f6da91-f002-43e0-8843-db3fa8f30826`.
Orden cancelada: `7fe2437b-6625-45eb-96ae-0a5f5ffe2e5c`.

El script vuelve a producir evidencia verificable con IDs nuevos; no imprime tokens ni necesita servicios financieros externos. Para la presentación puedes grabar su ejecución junto con los endpoints, o usar estas pruebas como base para una colección Postman. La validación grupal sigue pendiente de conectar Market/Wallet/Portfolio reales del proyecto.

## Límite de entorno

Las pruebas y la demo anterior se ejecutaron en H2 con modo PostgreSQL. El Compose de PostgreSQL 16 no se ejecutó: no había Docker disponible. Se intentó una base aislada PostgreSQL 14 instalada en el equipo, pero el sandbox rechazó la creación de memoria compartida (`shmget: Operation not permitted`), antes de aplicar migraciones. Por tanto, este registro **no afirma validación real en PostgreSQL**; debe ejecutarse el Compose en el entorno del equipo antes del merge de integración.
