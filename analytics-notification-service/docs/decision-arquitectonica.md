# Decisión arquitectónica — Panel de actividad y notificaciones (Estudiante 6)

## Contexto

El enunciado pide construir un resumen de actividad (compras y ventas del periodo, top 3 de acciones) y una
notificación sencilla cuando se ejecuta una orden o se alcanza una alerta, **reutilizando el CSV y el MapReduce del
proyecto intermedio**, sin montar otro motor Big Data ni infraestructura nueva compleja, y con la misma tecnología
que el resto del equipo (Spring Boot 3.5, Java 21, PostgreSQL, Flyway, JWT como en user-service).

## Decisiones

**1. Un servicio con dos módulos internos (`analytics` y `notification`), alimentado por eventos.**
Los dos módulos base consumen el mismo evento (contrato *Order → Analytics/Notification*), así que comparten la
entrada, la deduplicación y la transacción. Separarlos en dos despliegues obligaría a duplicar seguridad, base de
datos y consumo de eventos para una funcionalidad pequeña. Los paquetes no dependen entre sí, de modo que se
pueden separar más adelante sin reescribir la lógica.

**2. MapReduce reutilizado como núcleo de Java puro, ejecutado en memoria.**
`MapReduceEngine` reproduce el modelo *map → shuffle → reduce* del proyecto intermedio y el resumen se calcula con
dos trabajos (`totales-por-lado` y `volumen-por-simbolo`). La entrada es la unión del **CSV histórico** del proyecto
intermedio y de las **operaciones recibidas por eventos**, convertidas al mismo `TradeRecord`. El volumen de la demo
cabe en memoria, así que no hace falta Hadoop/Spark (regla del enunciado). El núcleo no depende de Spring: se prueba
de forma aislada y las funciones `map`/`reduce` se pueden llevar sin cambios al motor original si se quisiera.
Cada respuesta incluye `processing.mapReduce` y `processing.csv` como evidencia del procesamiento.

**3. Lectura del CSV por nombre de columna y tolerante a errores.**
El lector localiza las columnas por nombre con alias (`order_id`, `ticker`, `price`, `fecha`…) para aceptar el
formato existente sin reescribirlo. Una fila inválida se descarta y se registra; un CSV ausente no impide arrancar:
el resumen se calcula con los eventos y lo indica (degradación controlada).

**4. Entrada de eventos por HTTP interno, idempotente y transaccional.**
`POST /internal/v1/events` (token de servicio con scope `events:publish`) evita depender de un broker concreto. El
`eventId` se registra con `INSERT … ON CONFLICT DO NOTHING` **en la misma transacción** que la operación y la
notificación. Resultado: un evento repetido no se aplica dos veces, una orden cuenta una sola vez aunque llegue con
otro `eventId` (restricción `UNIQUE (order_id)`) y, si la base falla a mitad, no queda nada a medias y el productor
puede reintentar. El listener de un bus solo tendría que llamar al mismo servicio.

**5. Seguridad y errores idénticos a user-service.**
Mismo emisor, audiencia, JWKS/HS256-local y claim `user_id`. Cada usuario solo ve sus notificaciones porque el
`userId` sale del token, nunca de la URL. Errores en RFC 9457 con `code`.

## Alternativas descartadas

| Alternativa | Por qué no |
|---|---|
| Dos microservicios separados | Duplica infraestructura para una funcionalidad pequeña; mismo evento de entrada |
| Hadoop/Spark o un job batch aparte | El enunciado lo descarta; el volumen cabe en memoria |
| Precalcular y guardar el resumen | Más estado que mantener coherente; calcular al vuelo es suficiente con este volumen |
| Consultar Order por REST para cada resumen | Acoplamiento temporal: si Order cae, el panel cae |
| Consumir directamente del broker | No exigido y ata el módulo a una tecnología concreta; queda como extensión |

## Consecuencias

- El resumen se recalcula en cada consulta: correcto para la demo; con millones de filas habría que precalcular.
- El CSV se carga al arrancar; para cambiarlo hay que reiniciar el servicio.
- Las notificaciones se consultan (pull) desde el panel cada 5 s; no hay push (correo, WebSocket).
