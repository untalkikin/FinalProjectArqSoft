# StockMarket 2.0

Proyecto académico de Arquitectura del Software. Solo precios, saldos y posiciones simulados; sin dinero real ni servicios financieros externos.

| Módulo | Contribución | Documentación |
|---|---|---|
| User Service | Perfiles e identidad; código existente | [Ejecutar y contratos](user-service/README.md) |
| Order Service | Estudiante 3: órdenes limitadas y cancelación | [Ejecutar, demo y pruebas](order-service/README.md) |

El código de los servicios Market, Wallet y Portfolio del proyecto intermedio no estaba en este repositorio al desarrollar Order Service. Por eso su demo es independiente y usa mocks explícitos. La integración real requiere acordar los [contratos](order-service/docs/contracts.md), sin reemplazar el trabajo de sus responsables.
