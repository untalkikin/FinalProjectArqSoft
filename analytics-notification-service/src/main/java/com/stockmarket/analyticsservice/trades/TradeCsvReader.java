package com.stockmarket.analyticsservice.trades;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Lee el CSV de transacciones del proyecto intermedio y lo convierte en {@link TradeRecord}.
 *
 * <ul>
 *   <li>La primera línea es la cabecera. Las columnas se localizan por nombre (no por posición) y se aceptan
 *       alias habituales ({@code order_id}, {@code ticker}, {@code price}, {@code date}...), para adaptarse al
 *       formato existente sin reescribirlo.</li>
 *   <li>Separador {@code ,} o {@code ;} (se detecta en la cabecera). Se admiten campos entre comillas.</li>
 *   <li>Una fila inválida no detiene la lectura: se descarta y se informa en {@link Result#rejected()}.</li>
 *   <li>Fechas: ISO-8601 con zona ({@code 2026-11-03T15:20:00Z}), sin zona ({@code 2026-11-03T15:20:00} o
 *       {@code 2026-11-03 15:20:00}) o solo fecha ({@code 2026-11-03}). Las fechas sin zona se interpretan en la
 *       zona configurada (UTC por defecto).</li>
 * </ul>
 */
public final class TradeCsvReader {

    /** Columnas obligatorias. Las demás son opcionales. */
    static final List<String> REQUIRED = List.of("symbol", "side", "quantity", "executionPrice", "timestamp");

    private static final Map<String, String> ALIASES = aliases();

    private final ZoneId defaultZone;

    public TradeCsvReader() {
        this(ZoneId.of("UTC"));
    }

    public TradeCsvReader(ZoneId defaultZone) {
        this.defaultZone = Objects.requireNonNull(defaultZone, "defaultZone");
    }

    public Result read(Reader source) throws IOException {
        List<TradeRecord> records = new ArrayList<>();
        List<RejectedRow> rejected = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(source)) {
            String header = reader.readLine();
            int lineNumber = 1;
            while (header != null && header.isBlank()) {
                header = reader.readLine();
                lineNumber++;
            }
            if (header == null) {
                throw new InvalidCsvException("El CSV está vacío: falta la cabecera");
            }
            header = stripBom(header);
            char delimiter = header.indexOf(';') >= 0 && header.indexOf(',') < 0 ? ';' : ',';
            Map<String, Integer> columns = mapColumns(split(header, delimiter));
            List<String> missing = REQUIRED.stream().filter(c -> !columns.containsKey(c)).toList();
            if (!missing.isEmpty()) {
                throw new InvalidCsvException("Faltan columnas obligatorias en la cabecera: " + missing);
            }

            String line;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (line.isBlank()) {
                    continue;
                }
                try {
                    records.add(toRecord(split(line, delimiter), columns, lineNumber));
                } catch (IllegalArgumentException e) {
                    rejected.add(new RejectedRow(lineNumber, e.getMessage()));
                }
            }
        }
        return new Result(List.copyOf(records), List.copyOf(rejected));
    }

    private TradeRecord toRecord(List<String> fields, Map<String, Integer> columns, int lineNumber) {
        String orderId = value(fields, columns, "orderId");
        String quantityRaw = required(fields, columns, "quantity");
        String priceRaw = required(fields, columns, "executionPrice");
        String sideRaw = required(fields, columns, "side");

        long quantity;
        try {
            quantity = new BigDecimal(quantityRaw).longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
            throw new IllegalArgumentException("quantity no es un entero válido: '" + quantityRaw + "'");
        }
        BigDecimal price;
        try {
            price = new BigDecimal(priceRaw);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("executionPrice no es un número válido: '" + priceRaw + "'");
        }
        TradeSide side = TradeSide.parse(sideRaw)
                .orElseThrow(() -> new IllegalArgumentException("side no reconocido: '" + sideRaw + "'"));

        return new TradeRecord(
                orderId == null ? "csv-line-" + lineNumber : orderId,
                value(fields, columns, "userId"),
                required(fields, columns, "symbol"),
                side,
                quantity,
                price,
                value(fields, columns, "status"),
                parseTimestamp(required(fields, columns, "timestamp")),
                TradeRecord.Source.CSV_HISTORY);
    }

    Instant parseTimestamp(String raw) {
        String text = raw.trim();
        try {
            return OffsetDateTime.parse(text).toInstant();
        } catch (DateTimeParseException ignored) {
            // probar los siguientes formatos
        }
        try {
            return LocalDateTime.parse(text.replace(' ', 'T')).atZone(defaultZone).toInstant();
        } catch (DateTimeParseException ignored) {
            // probar solo fecha
        }
        try {
            return LocalDate.parse(text).atStartOfDay(defaultZone).toInstant();
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("timestamp no tiene un formato ISO-8601 válido: '" + raw + "'");
        }
    }

    private static String required(List<String> fields, Map<String, Integer> columns, String name) {
        String value = value(fields, columns, name);
        if (value == null) {
            throw new IllegalArgumentException("falta el valor de " + name);
        }
        return value;
    }

    private static String value(List<String> fields, Map<String, Integer> columns, String name) {
        Integer index = columns.get(name);
        if (index == null || index >= fields.size()) {
            return null;
        }
        String value = fields.get(index).trim();
        return value.isEmpty() ? null : value;
    }

    private static Map<String, Integer> mapColumns(List<String> header) {
        Map<String, Integer> columns = new HashMap<>();
        for (int i = 0; i < header.size(); i++) {
            String canonical = ALIASES.get(normalize(header.get(i)));
            if (canonical != null) {
                columns.putIfAbsent(canonical, i);
            }
        }
        return columns;
    }

    /** División de una línea CSV con soporte de comillas dobles ("a,b" y "" como comilla escapada). */
    static List<String> split(String line, char delimiter) {
        List<String> fields = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    current.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == delimiter) {
                fields.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        fields.add(current.toString());
        return fields;
    }

    private static String normalize(String column) {
        return column.trim().toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace(" ", "");
    }

    private static String stripBom(String text) {
        return text.startsWith("﻿") ? text.substring(1) : text;
    }

    private static Map<String, String> aliases() {
        Map<String, String> map = new HashMap<>();
        alias(map, "orderId", "orderid", "order", "id", "operationid", "transactionid");
        alias(map, "userId", "userid", "user", "usuario", "investorid");
        alias(map, "symbol", "symbol", "ticker", "accion", "simbolo", "stock");
        alias(map, "side", "side", "type", "operation", "operationtype", "tipo", "operacion");
        alias(map, "quantity", "quantity", "qty", "shares", "cantidad");
        alias(map, "executionPrice", "executionprice", "price", "precio", "executedprice");
        alias(map, "status", "status", "estado");
        alias(map, "timestamp", "timestamp", "executedat", "date", "datetime", "fecha", "createdat");
        return Map.copyOf(map);
    }

    private static void alias(Map<String, String> map, String canonical, String... names) {
        for (String name : names) {
            map.put(name, canonical);
        }
    }

    /** Resultado de la lectura: filas válidas y filas descartadas con el motivo. */
    public record Result(List<TradeRecord> records, List<RejectedRow> rejected) {
    }

    /** Fila descartada (número de línea del fichero, empezando en 1 para la cabecera). */
    public record RejectedRow(int line, String reason) {
    }

    /** El fichero no se puede usar (vacío o sin las columnas obligatorias). */
    public static class InvalidCsvException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        public InvalidCsvException(String message) {
            super(message);
        }
    }
}
