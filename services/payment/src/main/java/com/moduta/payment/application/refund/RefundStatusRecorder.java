package com.moduta.payment.application.refund;

import com.moduta.payment.application.port.RefundEventPort;
import com.moduta.payment.application.refund.mapper.RefundResultMapper;
import com.moduta.payment.domain.history.ActorType;
import com.moduta.payment.domain.history.StatusHistory;
import com.moduta.payment.domain.history.StatusHistoryRepository;
import com.moduta.payment.domain.payment.PaymentItem;
import com.moduta.payment.domain.payment.PaymentItemRepository;
import com.moduta.payment.domain.refund.Refund;
import com.moduta.payment.domain.refund.RefundStatus;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 환불의 상태를 바꾼 기능이 같은 트랜잭션에서 함께 저장할 것. 이력을 남기고, 완료면 EV-PAY-02, 실패면 EV-PAY-03을 보낸다. */
@Component
@RequiredArgsConstructor
class RefundStatusRecorder {

    private final StatusHistoryRepository histories;
    private final PaymentItemRepository items;
    private final RefundEventPort events;
    private final RefundResultMapper mapper;

    /**
     * @param refund 상태를 바꾼 다음의 환불
     * @param from 바꾸기 전 상태. 새로 접수했으면 null
     */
    void record(Refund refund, @Nullable RefundStatus from, ActorType actor, OffsetDateTime at) {
        histories.save(StatusHistory.create(refund, from, actor, at));
        switch (refund.getStatus()) {
            case PROCESSING -> {}
            case COMPLETED -> {
                PaymentItem item = items.findByPaymentItemIdAndPaymentIdAndTenantId(
                                refund.getPaymentItemId(), refund.getPaymentId(), refund.getTenantId())
                        .orElseThrow();
                events.publishCompleted(mapper.toResult(refund), item.getItemType());
            }
            case FAILED -> events.publishFailed(mapper.toResult(refund), at);
        }
    }
}
