package com.moduta.rental.regional.infra.event.publish;

import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.rental.regional.application.port.LongUnrecoveredEventPort;
import com.moduta.rental.regional.domain.bike.LongUnrecovered;
import com.moduta.rental.regional.infra.event.publish.dto.LongUnrecoveredChangedPayload;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
class LongUnrecoveredEventPublisher implements LongUnrecoveredEventPort {

    private static final EventType<LongUnrecoveredChangedPayload> TYPE =
            new EventType<>("EV-RNT-04", 1, LongUnrecoveredChangedPayload.class);

    private final Outbox outbox;

    @Override
    public void publishChanged(LongUnrecovered change, OffsetDateTime sentAt) {
        LongUnrecoveredChangedPayload payload = LongUnrecoveredChangedPayload.builder()
                .bikeNo(change.bikeNo())
                .longUnrecovered(change.isLongUnrecovered())
                .longChangeSeq(change.changeSeq())
                .changedAt(KoreanTime.of(change.changedAt().toInstant()))
                .build();
        outbox.add(OutboxEvent.of(TYPE, "long-unrecovered-changed", change.bikeNo(), payload)
                .withOccurredAt(sentAt.toInstant()));
    }
}
