package com.moduta.mileage.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.mileage.application.withdrawal.ExpireWithdrawnMileage;
import com.moduta.mileage.application.withdrawal.ExpireWithdrawnMileage.Command;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-ACC-04 탈퇴 확정을 받아 F-MIL-09 회원 탈퇴 마일리지 소멸을 실행한다. */
@Component
@RequiredArgsConstructor
public class WithdrawalConfirmedHandler {

    private static final EventType<Payload> TYPE = new EventType<>("EV-ACC-04", 1, Payload.class);

    private final MileageEventReader eventReader;
    private final ExpireWithdrawnMileage expireWithdrawnMileage;

    @KafkaListener(topics = "central.account.withdrawal-confirmed")
    public void handle(EventEnvelope event) {
        eventReader.dispatch(event, TYPE, payload -> expireWithdrawnMileage.execute(toCommand(event, payload)));
    }

    private static Command toCommand(EventEnvelope event, Payload payload) {
        if (payload.userId() == null || payload.userId().isBlank() || payload.confirmedAt() == null) {
            throw new UnreadableEventException("EV-ACC-04 필수 필드가 누락되었습니다: " + event.eventId());
        }
        return new Command(payload.userId(), payload.confirmedAt().toInstant());
    }

    record Payload(
            @Nullable String userId,
            @Nullable String withdrawalRequestId,
            @Nullable OffsetDateTime confirmedAt) {}
}
