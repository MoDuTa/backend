package com.moduta.billing.infra.event.consume;

import static com.moduta.billing.infra.event.consume.PayloadReader.require;

import com.moduta.billing.application.pass.ReleasePassUsage;
import com.moduta.billing.application.pass.dto.ReleasePassUsageCommand;
import com.moduta.billing.infra.event.consume.dto.PassMarkReleasedPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-RNT-08 이용권 사용 표시 해제를 받아 F-BIL-15 이용권 사용 표시 해제를 부른다. */
@Component
@RequiredArgsConstructor
public class PassMarkReleasedHandler {

    private static final EventType<PassMarkReleasedPayload> TYPE =
            new EventType<>("EV-RNT-08", 1, PassMarkReleasedPayload.class);

    private final EventProcessor events;
    private final ReleasePassUsage releasePassUsage;

    @KafkaListener(topics = "#{@regionTopics.of('rental', 'pass-mark-released')}")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> PayloadReader.apply(
                        PayloadReader.readRental(event, tenantId -> toCommand(tenantId, payload)),
                        releasePassUsage::execute));
    }

    private static ReleasePassUsageCommand toCommand(String tenantId, PassMarkReleasedPayload payload) {
        return ReleasePassUsageCommand.builder()
                .tenantId(tenantId)
                .rentRequestId(require(payload.getRentRequestId(), "rentRequestId"))
                .passId(require(payload.getPassId(), "passId"))
                .userId(payload.getUserId())
                .build();
    }
}
