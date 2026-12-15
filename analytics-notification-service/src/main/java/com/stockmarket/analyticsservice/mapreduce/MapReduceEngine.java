package com.stockmarket.analyticsservice.mapreduce;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Motor MapReduce en memoria y en un solo proceso: map → shuffle (agrupar por clave) → reduce.
 *
 * <p>No se monta un motor Big Data nuevo (regla del proyecto final): el volumen de datos del CSV y de los eventos
 * de la demo cabe en memoria. Si el equipo quiere volver a ejecutar el job en el motor del proyecto intermedio,
 * las funciones {@code map} y {@code reduce} de cada {@link MapReduceJob} se trasladan sin cambios.</p>
 */
public final class MapReduceEngine {

    private MapReduceEngine() {
    }

    public static <I, K, V, R> MapReduceResult<K, R> run(MapReduceJob<I, K, V, R> job, Iterable<? extends I> inputs) {
        Objects.requireNonNull(job, "job");
        Objects.requireNonNull(inputs, "inputs");

        // 1. Map
        List<KeyValue<K, V>> intermediate = new ArrayList<>();
        long inputRecords = 0;
        for (I input : inputs) {
            inputRecords++;
            job.map(input, (key, value) -> intermediate.add(new KeyValue<>(
                    Objects.requireNonNull(key, "clave nula emitida por map"), value)));
        }

        // 2. Shuffle: agrupar por clave (orden de primera aparición, resultado determinista)
        Map<K, List<V>> groups = new LinkedHashMap<>();
        for (KeyValue<K, V> pair : intermediate) {
            groups.computeIfAbsent(pair.key(), k -> new ArrayList<>()).add(pair.value());
        }

        // 3. Reduce
        Map<K, R> output = new LinkedHashMap<>();
        groups.forEach((key, values) -> output.put(key, job.reduce(key, List.copyOf(values))));

        return new MapReduceResult<>(output, new MapReduceResult.Counters(inputRecords, intermediate.size(),
                groups.size()));
    }

    /** Par intermedio emitido por la fase map. */
    public record KeyValue<K, V>(K key, V value) {
    }
}
