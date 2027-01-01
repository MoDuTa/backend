package com.moduta.billing.infra.event.consume;

import com.moduta.billing.application.opscase.ApplyOperatorState;
import com.moduta.billing.domain.opscase.OperatorState;
import com.moduta.billing.infra.event.consume.dto.BillingOperatorStatusChangedPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-ACC-08 청구 운영 담당자 계정 상태 변경을 받아 F-BIL-21 미결 결제·환불 상태 확인(담당자 상태 확인)을 부른다. */
@Component
@RequiredArgsConstructor
public class BillingOperatorStatusChangedHandler {

    private static final EventType<BillingOperatorStatusChangedPayload> TYPE =
            new EventType<>("EV-ACC-08", 1, BillingOperatorStatusChangedPayload.class);

    private final EventProcessor events;
    private final ApplyOperatorState applyOperatorState;

    @KafkaListener(topics = "central.account.billing-operator-status-changed")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> applyOperatorState.execute(PayloadReader.readMember(() ->
                        OperatorState.of(payload.getAccountId(), payload.getStatus(), payload.getStateVersion()))));
    }
}
