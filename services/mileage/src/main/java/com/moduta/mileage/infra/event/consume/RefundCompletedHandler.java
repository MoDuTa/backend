package com.moduta.mileage.infra.event.consume;

import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.UnreadableEventException;
import com.moduta.mileage.application.payment.RestoreRefundMileage;
import com.moduta.mileage.application.payment.RestoreRefundMileage.Command;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-PAY-02 환불 완료를 받아 F-MIL-07 마일리지 환불 복구(또는 탈퇴 소멸)를 실행한다. */
@Component
@RequiredArgsConstructor
public class RefundCompletedHandler {

    private static final EventType<Payload> TYPE = new EventType<>("EV-PAY-02", 1, Payload.class);

    private final MileageEventReader eventReader;
    private final RestoreRefundMileage restoreRefundMileage;

    @KafkaListener(topics = "central.payment.refund-completed")
    public void handle(EventEnvelope event) {
        eventReader.dispatch(event, TYPE, payload -> restoreRefundMileage.execute(toCommand(event, payload)));
    }

    private static Command toCommand(EventEnvelope event, Payload payload) {
        if (payload.paymentId() == null
                || payload.paymentId().isBlank()
                || payload.refundReasonId() == null
                || payload.refundReasonId().isBlank()
                || payload.userId() == null
                || payload.userId().isBlank()
                || payload.tenantId() == null
                || payload.tenantId().isBlank()
                || payload.mileageRestoreAmount() == null
                || payload.completedAt() == null) {
            throw new UnreadableEventException("EV-PAY-02 필수 필드가 누락되었습니다: " + event.eventId());
        }
        return new Command(
                payload.paymentId(),
                payload.refundReasonId(),
                payload.userId(),
                payload.tenantId(),
                payload.mileageRestoreAmount(),
                payload.completedAt().toInstant());
    }

    record Payload(
            @Nullable String paymentId,
            @Nullable String refundReasonId,
            @Nullable String userId,
            @Nullable String tenantId,
            @Nullable Integer mileageRestoreAmount,
            @Nullable OffsetDateTime completedAt) {}
}
