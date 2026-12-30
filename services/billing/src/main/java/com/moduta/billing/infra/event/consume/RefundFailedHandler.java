package com.moduta.billing.infra.event.consume;

import com.moduta.billing.application.charge.ApplyDiffRefundResult;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Failed;
import com.moduta.billing.infra.event.consume.dto.RefundFailedPayload;
import com.moduta.common.event.EventEnvelope;
import com.moduta.common.event.EventType;
import com.moduta.common.event.consume.EventProcessor;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** EV-PAY-03 환불 실패를 받아 F-BIL-19 환불 최종 결과 반영을 부른다. */
@Component
@RequiredArgsConstructor
public class RefundFailedHandler {

    private static final EventType<RefundFailedPayload> TYPE =
            new EventType<>("EV-PAY-03", 1, RefundFailedPayload.class);

    /** 차액 환불의 환불 사유 번호({@code 대여 번호:차수:시도 순번})에만 있다. 이 이벤트에는 항목의 종류가 없다 */
    private static final String DIFF_REFUND_SEPARATOR = ":";

    private final EventProcessor events;
    private final ApplyDiffRefundResult applyDiffRefundResult;

    @KafkaListener(topics = "central.payment.refund-failed")
    public void handle(EventEnvelope event) {
        events.process(
                event,
                TYPE,
                payload -> applyDiffRefundResult.execute(
                        PayloadReader.read(event, event.tenantId(), tenantId -> toCommand(tenantId, payload))));
    }

    private static ApplyRefundResultCommand toCommand(String tenantId, RefundFailedPayload payload) {
        String refundReasonId = PayloadReader.require(payload.getRefundReasonId(), "refundReasonId");
        if (!refundReasonId.contains(DIFF_REFUND_SEPARATOR)) {
            // 이용권 환불은 아직 요청하지 않는다. 처리한 것으로 끝내면 이용권이 환불 중으로 남아 실패 토픽에 남긴다
            throw new IllegalArgumentException("요청한 적이 없는 종류의 환불입니다: " + refundReasonId);
        }
        return ApplyRefundResultCommand.of(
                refundReasonId,
                payload.getPaymentId(),
                payload.getPaymentItemId(),
                null,
                tenantId,
                Failed.of(payload.getRefundId(), payload.getFailReason(), payload.getDeclineReason()));
    }
}
