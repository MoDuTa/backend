package com.moduta.common.event.region;

import com.moduta.common.event.EventEnvelope;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.annotation.KafkaListener;

/** 모든 지자체의 지역 토픽을 받는 작은 중앙 서비스 */
@SpringBootApplication
class RegionTestApplication {

    @Bean
    RideHandler rideHandler() {
        return new RideHandler();
    }

    static class RideHandler {

        final List<String> received = new CopyOnWriteArrayList<>();

        @KafkaListener(topics = "#{@regionTopics.of('rental', 'ride-ended')}")
        void handle(EventEnvelope event) {
            received.add(event.tenantId() + " " + event.payload().path("name").asString());
            if (event.payload().path("name").asString().equals("고장")) {
                throw new IllegalStateException("계속 안 됨");
            }
        }
    }
}
