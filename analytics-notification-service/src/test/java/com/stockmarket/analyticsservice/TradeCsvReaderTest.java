package com.stockmarket.analyticsservice;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stockmarket.analyticsservice.trades.TradeCsvReader;
import com.stockmarket.analyticsservice.trades.TradeRecord;
import com.stockmarket.analyticsservice.trades.TradeSide;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import org.junit.jupiter.api.Test;

/** Lectura del CSV del proyecto intermedio: columnas por nombre, alias, fechas y filas inválidas. */
class TradeCsvReaderTest {

    private final TradeCsvReader reader = new TradeCsvReader();

    private TradeCsvReader.Result read(String csv) throws IOException {
        return reader.read(new StringReader(csv));
    }

    @Test
    void readsContractColumns() throws IOException {
        TradeCsvReader.Result result = read("""
                orderId,userId,symbol,side,quantity,executionPrice,status,timestamp
                o-1,11111111-1111-4111-8111-111111111111,aapl,BUY,10,150.25,EXECUTED,2026-11-03T15:20:00Z
                """);

        assertEquals(1, result.records().size());
        assertTrue(result.rejected().isEmpty());
        TradeRecord trade = result.records().get(0);
        assertEquals("o-1", trade.orderId());
        assertEquals("AAPL", trade.symbol());
        assertEquals(TradeSide.BUY, trade.side());
        assertEquals(10, trade.quantity());
        assertEquals(new BigDecimal("1502.50"), trade.amount());
        assertEquals(Instant.parse("2026-11-03T15:20:00Z"), trade.executedAt());
        assertEquals(TradeRecord.Source.CSV_HISTORY, trade.source());
    }

    @Test
    void acceptsAliasesOtherOrderSemicolonAndSpanishSides() throws IOException {
        TradeCsvReader.Result result = read("""
                fecha;ticker;tipo;cantidad;precio
                2026-11-04 10:00:00;MSFT;COMPRA;5;400
                2026-11-05;MSFT;venta;2;410.5
                """);

        assertEquals(2, result.records().size());
        assertEquals(TradeSide.BUY, result.records().get(0).side());
        assertEquals(TradeSide.SELL, result.records().get(1).side());
        assertEquals(Instant.parse("2026-11-04T10:00:00Z"), result.records().get(0).executedAt());
        assertEquals(Instant.parse("2026-11-05T00:00:00Z"), result.records().get(1).executedAt());
        // Sin columna status se asume EXECUTED; sin orderId se genera uno con el número de línea.
        assertTrue(result.records().get(0).isExecuted());
        assertEquals("csv-line-2", result.records().get(0).orderId());
        assertNull(result.records().get(0).userId());
    }

    @Test
    void quotedFieldsAndBomAreSupported() throws IOException {
        TradeCsvReader.Result result = read("﻿symbol,side,quantity,price,date\n\"NVDA\",\"SELL\",\"3\",\"1,000.5\",2026-11-06\n"
                + "\"NVDA\",SELL,3,\"900.5\",2026-11-06\n");

        // "1,000.5" no es un número válido: la fila se descarta, la siguiente se lee.
        assertEquals(1, result.records().size());
        assertEquals(1, result.rejected().size());
        assertEquals(2, result.rejected().get(0).line());
    }

    @Test
    void invalidRowsAreRejectedWithLineAndReasonWithoutStoppingTheRead() throws IOException {
        TradeCsvReader.Result result = read("""
                symbol,side,quantity,executionPrice,timestamp
                AAPL,BUY,10,150,2026-11-03T15:20:00Z
                AAPL,HOLD,10,150,2026-11-03T15:20:00Z
                AAPL,BUY,-1,150,2026-11-03T15:20:00Z
                AAPL,BUY,1.5,150,2026-11-03T15:20:00Z
                AAPL,BUY,10,abc,2026-11-03T15:20:00Z
                AAPL,BUY,10,150,03/11/2026
                ,BUY,10,150,2026-11-03T15:20:00Z

                TSLA,SELL,1,200,2026-11-03T15:20:00Z
                """);

        assertEquals(2, result.records().size());
        assertEquals(6, result.rejected().size());
        assertEquals(3, result.rejected().get(0).line());
        assertTrue(result.rejected().get(0).reason().contains("side"));
        assertTrue(result.rejected().get(1).reason().contains("quantity"));
        assertTrue(result.rejected().get(5).reason().contains("symbol"));
    }

    @Test
    void missingRequiredColumnsFailsTheWholeFile() {
        TradeCsvReader.InvalidCsvException ex = assertThrows(TradeCsvReader.InvalidCsvException.class,
                () -> read("symbol,side,quantity\nAAPL,BUY,1\n"));
        assertTrue(ex.getMessage().contains("executionPrice"));
        assertTrue(ex.getMessage().contains("timestamp"));
    }

    @Test
    void emptyFileFails() {
        assertThrows(TradeCsvReader.InvalidCsvException.class, () -> read("\n\n"));
    }

    @Test
    void localTimestampsUseConfiguredZone() throws IOException {
        TradeCsvReader mexico = new TradeCsvReader(ZoneId.of("America/Mexico_City"));
        TradeCsvReader.Result result = mexico.read(new StringReader(
                "symbol,side,quantity,price,date\nAAPL,BUY,1,1,2026-11-03T09:00:00\n"));

        assertEquals(Instant.parse("2026-11-03T15:00:00Z"), result.records().get(0).executedAt());
    }
}
