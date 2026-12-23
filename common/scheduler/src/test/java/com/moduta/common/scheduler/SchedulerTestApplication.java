package com.moduta.common.scheduler;

import java.util.concurrent.atomic.AtomicReference;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

@SpringBootApplication
class SchedulerTestApplication {

    @Bean
    ProbeScheduler probeScheduler(JdbcTemplate jdbc) {
        return new ProbeScheduler(jdbc);
    }

    static class ProbeScheduler {

        private final JdbcTemplate jdbc;
        private final AtomicReference<Runnable> work = new AtomicReference<>(() -> {});

        ProbeScheduler(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        void setWork(Runnable next) {
            work.set(next);
        }

        @SchedulerLock(name = "F-PRB-01", lockAtMostFor = "1m", lockAtLeastFor = "10s")
        public void run() {
            jdbc.update("INSERT INTO done VALUES ('F-PRB-01')");
            work.get().run();
        }
    }
}
