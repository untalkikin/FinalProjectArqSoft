package com.stockmarket.analyticsservice.mapreduce;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Salida de un trabajo MapReduce y sus contadores (sirven como evidencia del procesamiento en la respuesta).
 */
public record MapReduceResult<K, R>(Map<K, R> output, Counters counters) {

    public MapReduceResult {
        output = Collections.unmodifiableMap(new LinkedHashMap<>(output));
    }

    /**
     * @param inputRecords registros leídos por la fase map
     * @param mapOutputPairs pares (clave, valor) emitidos por map
     * @param reduceGroups claves distintas que llegaron a reduce
     */
    public record Counters(long inputRecords, long mapOutputPairs, long reduceGroups) {
    }
}
