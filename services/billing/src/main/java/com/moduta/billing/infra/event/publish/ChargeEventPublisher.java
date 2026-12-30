package com.moduta.billing.infra.event.publish;

import com.moduta.billing.application.port.ChargeEventPort;
import com.moduta.billing.infra.event.publish.dto.ChargeProcessedPayload;
import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** EV-BIL-01 요금 처리 결과. */
@Component
@RequiredArgsConstructor
class ChargeEventPublisher implements ChargeEventPort {

    private static final EventType<ChargeProcessedPayload> PROCESSED =
            new EventType<>("EV-BIL-01", 1, ChargeProcessedPayload.class);
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final Outbox outbox;

    @Override
    public void publishProcessed(ProcessedCharge charge) {
        OffsetDateTime processedAt =
                charge.processedAt().atZoneSameInstant(KOREA).toOffsetDateTime();
        ChargeProcessedPayload payload = ChargeProcessedPayload.builder()
                .rentalId(charge.rentalId())
                .revision(charge.revision())
                .userId(charge.userId())
                .result(charge.result())
                .rejectReason(charge.rejectReason())
                .amount(charge.amount())
                .processedAt(processedAt)
                .build();
        outbox.add(OutboxEvent.of(PROCESSED, "charge-processed", charge.rentalId(), payload)
                .withTenant(new TenantId(charge.tenantId()))
                .withOccurredAt(processedAt.toInstant()));
    }
}
