package com.stockmarket.analyticsservice.mapreduce;

import java.util.List;

/**
 * Trabajo MapReduce con el mismo modelo que el procesamiento del proyecto intermedio:
 * <ol>
 *   <li><b>map</b>: cada registro de entrada emite cero o más pares (clave, valor). Aquí se filtran los registros
 *       que no aplican (por ejemplo, órdenes no ejecutadas o fuera del periodo).</li>
 *   <li><b>shuffle</b>: el motor agrupa los valores por clave ({@link MapReduceEngine}).</li>
 *   <li><b>reduce</b>: cada clave combina su lista de valores en un único resultado.</li>
 * </ol>
 * Este código es Java puro (sin Spring) para poder probarlo y reutilizarlo de forma aislada.
 *
 * @param <I> registro de entrada
 * @param <K> clave intermedia
 * @param <V> valor intermedio
 * @param <R> resultado de reduce por clave
 */
public interface MapReduceJob<I, K, V, R> {

    void map(I input, Emitter<K, V> emitter);

    R reduce(K key, List<V> values);

    /** Recibe los pares emitidos por {@link #map}. */
    @FunctionalInterface
    interface Emitter<K, V> {
        void emit(K key, V value);
    }
}
