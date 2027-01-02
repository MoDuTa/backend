package com.moduta.billing.infra.event.consume;

import static com.moduta.billing.infra.event.consume.PayloadReader.require;

import com.moduta.billing.application.withdrawal.ConfirmWithdrawal;
import com.moduta.billing.application.withdrawal.dto.ConfirmWithdrawalCommand;
import com.moduta.billing.infra.event.consume.dto.WithdrawalConfirmedPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-ACC-04 탈퇴 확정을 받아 F-BIL-20 회원 탈퇴 취소와 확정(2단계)을 부른다. */
@Component
@RequiredArgsConstructor
public class WithdrawalConfirmedHandler {

    private static final EventType<WithdrawalConfirmedPayload> TYPE =
            new EventType<>("EV-ACC-04", 1, WithdrawalConfirmedPayload.class);

    private final EventProcessor events;
    private final ConfirmWithdrawal confirmWithdrawal;

    @KafkaListener(topics = "central.account.withdrawal-confirmed")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> confirmWithdrawal.execute(PayloadReader.readMember(() -> toCommand(event, payload))));
    }

    private static ConfirmWithdrawalCommand toCommand(EventEnvelope event, WithdrawalConfirmedPayload payload) {
        return ConfirmWithdrawalCommand.builder()
                .userId(require(payload.getUserId(), "userId"))
                .withdrawalRequestId(require(payload.getWithdrawalRequestId(), "withdrawalRequestId"))
                .confirmedAt(require(payload.getConfirmedAt(), "confirmedAt"))
                .occurredAt(event.occurredAt())
                .build();
    }
}
