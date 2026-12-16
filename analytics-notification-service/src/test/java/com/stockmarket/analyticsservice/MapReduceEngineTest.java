package com.stockmarket.analyticsservice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stockmarket.analyticsservice.mapreduce.MapReduceEngine;
import com.stockmarket.analyticsservice.mapreduce.MapReduceJob;
import com.stockmarket.analyticsservice.mapreduce.MapReduceResult;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Motor MapReduce genérico (sin Spring): el clásico conteo de palabras y los contadores. */
class MapReduceEngineTest {

    /** Word count: el ejemplo canónico de MapReduce. */
    static final class WordCount implements MapReduceJob<String, String, Integer, Integer> {
        @Override
        public void map(String line, Emitter<String, Integer> emitter) {
            for (String word : line.toLowerCase().split("\\s+")) {
                if (!word.isBlank()) {
                    emitter.emit(word, 1);
                }
            }
        }

        @Override
        public Integer reduce(String key, List<Integer> values) {
            return values.stream().mapToInt(Integer::intValue).sum();
        }
    }

    @Test
    void groupsByKeyAndReduces() {
        MapReduceResult<String, Integer> result = MapReduceEngine.run(new WordCount(),
                List.of("AAPL MSFT aapl", "tsla AAPL", ""));

        assertEquals(Map.of("aapl", 3, "msft", 1, "tsla", 1), result.output());
        assertEquals(3, result.counters().inputRecords());
        assertEquals(5, result.counters().mapOutputPairs());
        assertEquals(3, result.counters().reduceGroups());
    }

    @Test
    void emptyInputProducesEmptyOutput() {
        MapReduceResult<String, Integer> result = MapReduceEngine.run(new WordCount(), List.of());

        assertTrue(result.output().isEmpty());
        assertEquals(0, result.counters().inputRecords());
    }

    @Test
    void outputKeepsFirstSeenKeyOrder() {
        MapReduceResult<String, Integer> result = MapReduceEngine.run(new WordCount(), List.of("b a b c"));

        assertEquals(List.of("b", "a", "c"), List.copyOf(result.output().keySet()));
    }
}
