package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.rental.regional.application.port.StationStockEventPort;
import com.moduta.rental.regional.domain.station.StationStock;
import com.moduta.rental.regional.infra.event.publish.dto.StationStockChangedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class StationStockEventPublisher implements StationStockEventPort {

    private static final EventType<StationStockChangedPayload> TYPE =
            new EventType<>("EV-RNT-05", 1, StationStockChangedPayload.class);

    private final Outbox outbox;

    @Override
    public void publishChanged(StationStock stock) {
        StationStockChangedPayload payload = StationStockChangedPayload.builder()
                .stationId(stock.stationId())
                .availableCount(stock.availableCount())
                .stockSeq(stock.stockSeq())
                .changedAt(KoreanTime.of(stock.changedAt().toInstant()))
                .resend(false)
                .build();
        outbox.add(OutboxEvent.of(TYPE, "station-stock-changed", stock.stationId(), payload)
                .withOccurredAt(stock.changedAt().toInstant()));
    }
}
