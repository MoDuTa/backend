package com.moduta.rental.central.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.rental.central.application.slot.ReleaseSlot;
import com.moduta.rental.central.domain.slot.ReleaseReason;
import com.moduta.rental.central.domain.slot.SlotRelease;
import com.moduta.rental.central.infra.event.consume.dto.SlotReleasedPayload;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-11 이용자 선점 자리 해제를 받아 F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 4)을 부른다. */
@Component
@RequiredArgsConstructor
public class SlotReleasedHandler {

    private static final EventType<SlotReleasedPayload> TYPE =
            new EventType<>("EV-RNT-11", 1, SlotReleasedPayload.class);

    private final EventProcessor events;
    private final ReleaseSlot releaseSlot;

    @KafkaListener(topics = "#{@regionTopics.of('rental', 'user-slot-released')}")
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, payload -> releaseSlot.execute(toRelease(event, payload)));
    }

    private static SlotRelease toRelease(EventEnvelope event, SlotReleasedPayload payload) {
        PayloadFields fields = new PayloadFields(event);
        String rentRequestId = fields.require(payload.getRentRequestId(), "rentRequestId");
        ReleaseReason reason = fields.require(payload.getReleaseReason(), "releaseReason");
        @Nullable Integer feeRevision = payload.getFeeRevision();
        @Nullable Integer feeAmount = payload.getFeeAmount();
        if (feeRevision != null || feeAmount != null) {
            if (reason != ReleaseReason.RENTAL_ENDED) {
                throw new UnreadableEventException(
                        "%s 대여 종료가 아닌 해제에 요금이 있습니다: %s %s".formatted(event.eventType(), reason, event.eventId()));
            }
            feeRevision = fields.requireAtLeast(feeRevision, 1, "feeRevision");
            feeAmount = fields.requireAtLeast(feeAmount, 0, "feeAmount");
        }
        return SlotRelease.builder()
                .rentRequestId(rentRequestId)
                .slotSeq(fields.requireAtLeast(payload.getSlotSeq(), 0, "slotSeq"))
                .userId(fields.require(payload.getUserId(), "userId"))
                .tenantId(fields.requireTenantOf(rentRequestId))
                .releaseReason(reason)
                .feeRevision(feeRevision)
                .feeAmount(feeAmount)
                .build();
    }
}
