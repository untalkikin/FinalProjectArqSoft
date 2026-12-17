package com.stockmarket.analyticsservice;

import com.stockmarket.analyticsservice.analytics.ActivitySummaryCalculator;
import com.stockmarket.analyticsservice.notification.NotificationFactory;
import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class AnalyticsNotificationApplication {

    public static void main(String[] args) {
        SpringApplication.run(AnalyticsNotificationApplication.class, args);
    }

    // Las clases del núcleo (MapReduce, reglas de notificación) son Java puro; aquí se registran como beans.

    @Bean
    ActivitySummaryCalculator activitySummaryCalculator() {
        return new ActivitySummaryCalculator();
    }

    @Bean
    NotificationFactory notificationFactory() {
        return new NotificationFactory();
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
