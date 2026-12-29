package com.moduta.rental.central.application.history;

import com.moduta.common.core.testing.MovableClock;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;

@TestConfiguration(proxyBeanMethods = false)
class HistoryTestConfig {

    @Bean
    @Primary
    MovableClock movableClock() {
        return MovableClock.at("2026-12-29T10:00:00");
    }

    @Bean
    HistoryFixture historyFixture(JdbcClient jdbc, MovableClock clock) {
        return new HistoryFixture(jdbc, clock);
    }
}
