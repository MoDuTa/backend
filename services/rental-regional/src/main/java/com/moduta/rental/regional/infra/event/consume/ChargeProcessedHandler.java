package com.moduta.rental.regional.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.rental.regional.application.fee.ApplyChargeResult;
import com.moduta.rental.regional.application.fee.dto.ApplyChargeResultCommand;
import com.moduta.rental.regional.domain.rental.ChargeResult;
import com.moduta.rental.regional.infra.event.consume.dto.ChargeProcessedPayload;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-BIL-01 요금 처리 결과를 받아 F-RNT-22 요금 처리 결과 반영을 부른다. */
@Component
@RequiredArgsConstructor
public class ChargeProcessedHandler {

    private static final EventType<ChargeProcessedPayload> TYPE =
            new EventType<>("EV-BIL-01", 1, ChargeProcessedPayload.class);

    private final EventProcessor events;
    private final ApplyChargeResult applyChargeResult;

    @KafkaListener(topics = "central.billing.charge-processed")
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, payload -> applyChargeResult.execute(read(event, payload)));
    }

    /** 계약과 다른 값은 다시 해도 같으므로 바로 실패 토픽으로 보낸다. */
    private static ApplyChargeResultCommand read(EventEnvelope event, ChargeProcessedPayload payload) {
        @Nullable String tenantId = event.tenantId();
        @Nullable String rentalId = payload.getRentalId();
        @Nullable Integer revision = payload.getRevision();
        @Nullable ChargeResult result = payload.getResult();
        @Nullable OffsetDateTime processedAt = payload.getProcessedAt();
        if (tenantId == null || rentalId == null || revision == null || result == null || processedAt == null) {
            throw new UnreadableEventException("EV-BIL-01 필수값이 없습니다: " + event.eventId());
        }
        if (!rentalId.startsWith(tenantId + "-") || revision < 1) {
            throw new UnreadableEventException("EV-BIL-01 봉투와 대여 번호의 지자체가 다르거나 차수가 잘못됐습니다: " + event.eventId());
        }
        boolean isRejected = result == ChargeResult.REJECTED;
        @Nullable String rejectReason = payload.getRejectReason();
        if (isRejected && (rejectReason == null || rejectReason.isBlank())) {
            throw new UnreadableEventException("EV-BIL-01 최종 거절에 사유가 없습니다: " + event.eventId());
        }
        return new ApplyChargeResultCommand(rentalId, revision, result, isRejected ? rejectReason : null, processedAt);
    }
}
