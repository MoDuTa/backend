package com.moduta.station.infra.event.consume;

import com.moduta.station.application.beacon.ReceiveInspection;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** F-STN-08 지역 Rental의 점검 필요 통지. DB 저장 실패 시 공통 Kafka 재시도에 맡긴다. */
@Component
@RequiredArgsConstructor
@Profile("!test")
public class BeaconInspectionHandler {
    private final ReceiveInspection receive;

    @KafkaListener(
            topics = "#{@regionTopics.of('rental','beacon-check-needed')}",
            groupId = "#{@deploymentNames.consumerGroup()}")
    public void onMessage(String message) {
        receive.execute(message);
    }
}
