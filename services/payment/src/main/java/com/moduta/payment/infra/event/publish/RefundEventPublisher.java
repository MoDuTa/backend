package com.moduta.payment.infra.event.publish;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import com.moduta.payment.application.port.RefundEventPort;
import com.moduta.payment.application.refund.dto.RefundResult;
import com.moduta.payment.domain.payment.ItemType;
import com.moduta.payment.infra.event.publish.dto.RefundCompletedPayload;
import com.moduta.payment.infra.event.publish.dto.RefundFailedPayload;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 환불 이벤트. 메시지 키를 결제 번호로 두어 같은 결제의 이벤트가 순서대로 간다. */
@Component
@RequiredArgsConstructor
class RefundEventPublisher implements RefundEventPort {

    private static final EventType<RefundCompletedPayload> COMPLETED =
            new EventType<>("EV-PAY-02", 1, RefundCompletedPayload.class);
    private static final EventType<RefundFailedPayload> FAILED =
            new EventType<>("EV-PAY-03", 1, RefundFailedPayload.class);
    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final Outbox outbox;

    @Override
    public void publishCompleted(RefundResult refund, ItemType itemType) {
        OffsetDateTime completedAt = Objects.requireNonNull(refund.getCompletedAt());
        RefundCompletedPayload payload = RefundCompletedPayload.builder()
                .refundId(refund.getRefundId())
                .refundReasonId(refund.getRefundReasonId())
                .paymentId(refund.getPaymentId())
                .paymentItemId(refund.getPaymentItemId())
                .userId(refund.getUserId())
                .tenantId(refund.getTenantId())
                .itemType(itemType.name())
                .amount(refund.getAmount())
                .cardCancelAmount(refund.getCardCancelAmount())
                .mileageRestoreAmount(refund.getMileageRestoreAmount())
                .completedAt(completedAt.atZoneSameInstant(KOREA).toOffsetDateTime())
                .build();
        outbox.add(OutboxEvent.of(COMPLETED, "refund-completed", refund.getPaymentId(), payload)
                .withTenant(new TenantId(refund.getTenantId()))
                .withOccurredAt(completedAt.toInstant()));
    }

    @Override
    public void publishFailed(RefundResult refund, OffsetDateTime failedAt) {
        RefundFailedPayload payload = RefundFailedPayload.builder()
                .refundId(refund.getRefundId())
                .refundReasonId(refund.getRefundReasonId())
                .paymentId(refund.getPaymentId())
                .paymentItemId(refund.getPaymentItemId())
                .failReason(Objects.requireNonNull(refund.getFailReason()))
                .declineReason(refund.getDeclineReason())
                .build();
        outbox.add(OutboxEvent.of(FAILED, "refund-failed", refund.getPaymentId(), payload)
                .withTenant(new TenantId(refund.getTenantId()))
                .withOccurredAt(failedAt.toInstant()));
    }
}
