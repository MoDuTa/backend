package com.moduta.common.event.probe;

import com.moduta.common.core.error.ErrorCode;
import com.moduta.common.core.error.FixedErrorCode;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.kafka.annotation.KafkaListener;

/** 자기 토픽을 자기가 받는 작은 서비스. 다른 시험 코드와 실행 모드를 읽어 들이지 않게 따로 둔다 */
@SpringBootApplication
public class EventTestApplication {

    public static final EventType<Probe> PROBED = new EventType<>("EV-PRB-01", 1, Probe.class);
    public static final EventType<Probe> URGENT = new EventType<>("EV-PRB-02", 1, Probe.class);
    public static final ErrorCode REJECTED = new FixedErrorCode("PRB_REJECTED", 409, "거절", false);

    public record Probe(String name, BigDecimal amount) {}

    @Bean
    ProbeHandler probeHandler(EventProcessor events, JdbcClient jdbc) {
        return new ProbeHandler(events, jdbc);
    }

    public static class ProbeHandler {

        private final EventProcessor events;
        private final JdbcClient jdbc;
        public final List<Probe> received = new CopyOnWriteArrayList<>();
        public volatile Consumer<Probe> work = probe -> {};

        ProbeHandler(EventProcessor events, JdbcClient jdbc) {
            this.events = events;
            this.jdbc = jdbc;
        }

        @KafkaListener(topics = "central.billing.probed")
        public void handle(EventEnvelope event) {
            events.process(event, PROBED, probe -> {
                received.add(probe);
                jdbc.sql("INSERT INTO probe VALUES (?)").param(probe.name()).update();
                work.accept(probe);
            });
        }
    }
}
