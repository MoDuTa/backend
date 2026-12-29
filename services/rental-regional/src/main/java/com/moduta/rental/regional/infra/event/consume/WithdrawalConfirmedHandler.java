package com.moduta.rental.regional.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.rental.regional.application.withdrawal.CleanWithdrawnUser;
import com.moduta.rental.regional.infra.event.consume.dto.WithdrawalConfirmedPayload;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-ACC-04 탈퇴 확정을 받아 F-RNT-27 탈퇴 잠금(탈퇴 확정 반영)을 부른다. 회원은 지자체에 속하지 않아 봉투에 지자체 번호가 없다. */
@Component
@RequiredArgsConstructor
public class WithdrawalConfirmedHandler {

    private static final EventType<WithdrawalConfirmedPayload> TYPE =
            new EventType<>("EV-ACC-04", 1, WithdrawalConfirmedPayload.class);

    private final EventProcessor events;
    private final CleanWithdrawnUser cleanWithdrawnUser;

    @KafkaListener(topics = "central.account.withdrawal-confirmed")
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, payload -> {
            @Nullable String userId = payload.getUserId();
            @Nullable String withdrawalRequestId = payload.getWithdrawalRequestId();
            @Nullable OffsetDateTime confirmedAt = payload.getConfirmedAt();
            if (userId == null || withdrawalRequestId == null || confirmedAt == null) {
                throw new UnreadableEventException("EV-ACC-04 필수값이 없습니다: " + event.eventId());
            }
            cleanWithdrawnUser.execute(userId, withdrawalRequestId, confirmedAt);
        });
    }
}
