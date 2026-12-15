package com.stockmarket.analyticsservice.analytics;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuración del resumen (prefijo {@code app.analytics}).
 *
 * @param historyCsv CSV de transacciones del proyecto intermedio ({@code classpath:} o {@code file:})
 * @param csvZone zona horaria para las fechas del CSV sin zona
 * @param defaultPeriodDays días hacia atrás cuando no se indica {@code from}
 * @param maxPeriodDays periodo máximo consultable
 */
@ConfigurationProperties(prefix = "app.analytics")
public record AnalyticsProperties(@DefaultValue("classpath:data/trades-history.csv") String historyCsv,
                                  @DefaultValue("UTC") String csvZone,
                                  @DefaultValue("30") int defaultPeriodDays,
                                  @DefaultValue("366") int maxPeriodDays) {
}
