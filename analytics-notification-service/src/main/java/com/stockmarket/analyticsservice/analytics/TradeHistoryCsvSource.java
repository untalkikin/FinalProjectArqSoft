package com.stockmarket.analyticsservice.analytics;

import com.stockmarket.analyticsservice.trades.TradeCsvReader;
import com.stockmarket.analyticsservice.trades.TradeRecord;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;

/**
 * Carga una vez, al arrancar, el CSV de transacciones del proyecto intermedio. Si el fichero no existe o no es
 * válido, el servicio arranca igual: el resumen se calcula solo con los eventos y lo indica en
 * {@code processing.csv} (degradación controlada en lugar de error).
 */
@Component
public class TradeHistoryCsvSource {

    private static final Logger log = LoggerFactory.getLogger(TradeHistoryCsvSource.class);

    private final String location;
    private final List<TradeRecord> records;
    private final int rejectedRows;
    private final String error;

    public TradeHistoryCsvSource(AnalyticsProperties props, ResourceLoader resourceLoader) {
        this.location = props.historyCsv();
        List<TradeRecord> loaded = List.of();
        int rejected = 0;
        String failure = null;
        Resource resource = resourceLoader.getResource(location);
        if (!resource.exists()) {
            failure = "No se encontró el CSV: " + location;
        } else {
            try (Reader reader = new InputStreamReader(resource.getInputStream(), StandardCharsets.UTF_8)) {
                TradeCsvReader.Result result = new TradeCsvReader(ZoneId.of(props.csvZone())).read(reader);
                loaded = result.records();
                rejected = result.rejected().size();
                result.rejected().forEach(row ->
                        log.warn("CSV {}: línea {} descartada: {}", location, row.line(), row.reason()));
            } catch (IOException | TradeCsvReader.InvalidCsvException e) {
                failure = "CSV no válido (" + location + "): " + e.getMessage();
            }
        }
        if (failure != null) {
            log.warn("{}. El resumen usará solo los eventos recibidos.", failure);
        } else {
            log.info("CSV histórico cargado: {} registros válidos, {} descartados ({})", loaded.size(), rejected,
                    location);
        }
        this.records = loaded;
        this.rejectedRows = rejected;
        this.error = failure;
    }

    /** Registros del CSV dentro de {@code [from, to)}. */
    public List<TradeRecord> recordsBetween(Instant from, Instant to) {
        return records.stream()
                .filter(t -> !t.executedAt().isBefore(from) && t.executedAt().isBefore(to))
                .toList();
    }

    public CsvStatus status() {
        return new CsvStatus(location, error == null, records.size(), rejectedRows, error);
    }

    /** Estado del CSV que se incluye en la respuesta como evidencia. */
    public record CsvStatus(String location, boolean available, int validRows, int rejectedRows, String error) {
    }
}
