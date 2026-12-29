package com.moduta.rental.central.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.rental.central.application.withdrawal.ReleaseWithdrawal;
import com.moduta.rental.central.infra.event.consume.dto.WithdrawalCanceledPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-ACC-03 탈퇴 취소를 받아 F-RNT-27 탈퇴 잠금(해제)을 부른다. */
@Component
@RequiredArgsConstructor
public class WithdrawalCanceledHandler {

    private static final EventType<WithdrawalCanceledPayload> TYPE =
            new EventType<>("EV-ACC-03", 1, WithdrawalCanceledPayload.class);

    private final EventProcessor events;
    private final ReleaseWithdrawal releaseWithdrawal;

    @KafkaListener(topics = "central.account.withdrawal-canceled")
    public void handle(EventEnvelope event) {
        PayloadFields fields = new PayloadFields(event);
        events.process(
                event,
                TYPE,
                payload -> releaseWithdrawal.execute(
                        fields.require(payload.getUserId(), "userId"),
                        fields.require(payload.getWithdrawalRequestId(), "withdrawalRequestId")));
    }
}
