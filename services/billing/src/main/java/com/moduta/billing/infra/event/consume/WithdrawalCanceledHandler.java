package com.moduta.billing.infra.event.consume;

import static com.moduta.billing.infra.event.consume.PayloadReader.require;

import com.moduta.billing.application.withdrawal.CancelWithdrawal;
import com.moduta.billing.infra.event.consume.dto.WithdrawalCanceledPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-ACC-03 탈퇴 취소를 받아 F-BIL-20 회원 탈퇴 취소와 확정(1단계)을 부른다. */
@Component
@RequiredArgsConstructor
public class WithdrawalCanceledHandler {

    private static final EventType<WithdrawalCanceledPayload> TYPE =
            new EventType<>("EV-ACC-03", 1, WithdrawalCanceledPayload.class);

    private final EventProcessor events;
    private final CancelWithdrawal cancelWithdrawal;

    @KafkaListener(topics = "central.account.withdrawal-canceled")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> cancelWithdrawal.execute(
                        PayloadReader.readMember(() -> require(payload.getUserId(), "userId")),
                        PayloadReader.readMember(
                                () -> require(payload.getWithdrawalRequestId(), "withdrawalRequestId"))));
    }
}
