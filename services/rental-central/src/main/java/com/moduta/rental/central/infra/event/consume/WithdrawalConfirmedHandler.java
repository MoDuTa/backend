package com.moduta.rental.central.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.rental.central.application.withdrawal.ConfirmWithdrawal;
import com.moduta.rental.central.infra.event.consume.dto.WithdrawalConfirmedPayload;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-ACC-04 탈퇴 확정을 받아 F-RNT-27 탈퇴 잠금(탈퇴 완료)과 F-RNT-34 중앙 이용 내역 반영(E3)을 부른다. */
@Component
@RequiredArgsConstructor
public class WithdrawalConfirmedHandler {

    private static final EventType<WithdrawalConfirmedPayload> TYPE =
            new EventType<>("EV-ACC-04", 1, WithdrawalConfirmedPayload.class);

    private final EventProcessor events;
    private final ConfirmWithdrawal confirmWithdrawal;

    @KafkaListener(topics = "central.account.withdrawal-confirmed")
    public void handle(EventEnvelope event) {
        PayloadFields fields = new PayloadFields(event);
        events.process(
                event,
                TYPE,
                payload -> confirmWithdrawal.execute(
                        fields.require(payload.getUserId(), "userId"),
                        fields.require(payload.getWithdrawalRequestId(), "withdrawalRequestId"),
                        fields.require(payload.getConfirmedAt(), "confirmedAt")));
    }
}
