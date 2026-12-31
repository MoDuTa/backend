package com.moduta.billing.infra.event.consume;

import com.moduta.billing.application.charge.ApplyDiffRefundResult;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand;
import com.moduta.billing.application.charge.dto.ApplyRefundResultCommand.Failed;
import com.moduta.billing.application.pass.ApplyPassRefundResult;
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

    /** 차액 환불의 환불 사유 번호({@code 대여 번호:차수:시도 순번})에만 있다. 이 이벤트에는 항목의 종류가 없어 번호로 이용권 환불과 나눈다 */
    private static final String DIFF_REFUND_SEPARATOR = ":";

    private final EventProcessor events;
    private final ApplyDiffRefundResult applyDiffRefundResult;
    private final ApplyPassRefundResult applyPassRefundResult;

    @KafkaListener(topics = "central.payment.refund-failed")
    public void handle(EventEnvelope event) {
        events.process(event, TYPE, payload -> {
            ApplyRefundResultCommand command =
                    PayloadReader.read(event, event.tenantId(), tenantId -> toCommand(tenantId, payload));
            if (command.getRefundReasonId().contains(DIFF_REFUND_SEPARATOR)) {
                applyDiffRefundResult.execute(command);
            } else {
                applyPassRefundResult.execute(command);
            }
        });
    }

    private static ApplyRefundResultCommand toCommand(String tenantId, RefundFailedPayload payload) {
        return ApplyRefundResultCommand.fromEvent(
                payload.getRefundReasonId(),
                payload.getPaymentId(),
                payload.getPaymentItemId(),
                null,
                tenantId,
                Failed.fromEvent(payload.getRefundId(), payload.getFailReason(), payload.getDeclineReason()));
    }
}
