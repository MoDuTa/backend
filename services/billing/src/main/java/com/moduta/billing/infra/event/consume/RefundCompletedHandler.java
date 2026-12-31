package com.moduta.billing.infra.event.consume;

import com.moduta.billing.application.charge.ApplyDiffRefundResult;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Completed;
import com.moduta.billing.infra.event.consume.dto.RefundCompletedPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-PAY-02 환불 완료를 받아 F-BIL-19 환불 최종 결과 반영을 부른다. */
@Component
@RequiredArgsConstructor
public class RefundCompletedHandler {

    private static final EventType<RefundCompletedPayload> TYPE =
            new EventType<>("EV-PAY-02", 1, RefundCompletedPayload.class);
    private static final String ARREARS = "ARREARS";

    private final EventProcessor events;
    private final ApplyDiffRefundResult applyDiffRefundResult;

    @KafkaListener(topics = "central.payment.refund-completed")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> applyDiffRefundResult.execute(
                        PayloadReader.read(event, payload.getTenantId(), tenantId -> toCommand(tenantId, payload))));
    }

    private static ApplyRefundResultCommand toCommand(String tenantId, RefundCompletedPayload payload) {
        if (!ARREARS.equals(payload.getItemType())) {
            // 이용권 환불은 아직 요청하지 않는다. 처리한 것으로 끝내면 환불한 이용권을 계속 쓸 수 있어 실패 토픽에 남긴다
            throw new IllegalArgumentException("요청한 적이 없는 종류의 환불입니다: " + payload.getItemType());
        }
        return ApplyRefundResultCommand.of(
                payload.getRefundReasonId(),
                payload.getPaymentId(),
                payload.getPaymentItemId(),
                PayloadReader.require(payload.getUserId(), "userId"),
                tenantId,
                Completed.of(
                        payload.getRefundId(),
                        payload.getAmount(),
                        payload.getCardCancelAmount(),
                        payload.getMileageRestoreAmount(),
                        payload.getCompletedAt()));
    }
}
