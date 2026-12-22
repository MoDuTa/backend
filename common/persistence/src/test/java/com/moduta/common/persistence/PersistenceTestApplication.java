package com.moduta.common.persistence;

import com.moduta.common.core.testing.MovableClock;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class PersistenceTestApplication {

    @Bean
    MovableClock clock() {
        return MovableClock.at("2026-12-22T09:00:00");
    }
}
