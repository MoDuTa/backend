package com.moduta.prediction.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.prediction.application.collect.RecordStockChange;
import com.moduta.prediction.domain.stock.StockChange;
import com.moduta.prediction.infra.event.consume.dto.StationStockChangedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-05 대여소별 재고 변경을 받아 F-PRD-03 재고·이용 기록 남기기를 부른다. */
@Component
@RequiredArgsConstructor
public class StationStockChangedHandler {

    private static final EventType<StationStockChangedPayload> TYPE =
            new EventType<>("EV-RNT-05", 1, StationStockChangedPayload.class);

    private final EventProcessor events;
    private final RecordStockChange recordStockChange;

    @KafkaListener(topics = "#{@regionTopics.of('rental','station-stock-changed')}")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> recordStockChange.execute(PayloadReader.read(
                        event,
                        tenantId -> StockChange.of(
                                tenantId,
                                payload.getStationId(),
                                payload.getAvailableCount(),
                                payload.getStockSeq(),
                                payload.getChangedAt(),
                                payload.getResend()))));
    }
}
