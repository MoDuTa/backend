package com.moduta.payment.application.payment;

import com.moduta.payment.application.payment.mapper.PaymentResultMapper;
import com.moduta.payment.application.port.PaymentEventPort;
import com.moduta.payment.domain.history.ActorType;
import com.moduta.payment.domain.history.StatusHistory;
import com.moduta.payment.domain.history.StatusHistoryRepository;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentItemRepository;
import com.moduta.payment.domain.payment.PaymentStatus;
import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * 결제의 상태를 바꾼 기능이 같은 트랜잭션에서 함께 저장할 것. 이력을 남기고, 결제가 끝났으면 EV-PAY-01을 보낸다.
 *
 * <p>결제를 끝내는 기능은 모두 이것을 부른다. 그래야 이력이나 이벤트가 빠진 종료가 생기지 않는다.
 */
@Component
@RequiredArgsConstructor
class PaymentStatusRecorder {

    private final StatusHistoryRepository histories;
    private final PaymentItemRepository items;
    private final PaymentEventPort events;
    private final PaymentResultMapper mapper;

    /**
     * @param payment 상태를 바꾼 다음의 결제
     * @param from 바꾸기 전 상태. 새로 만들었으면 null
     */
    void record(Payment payment, @Nullable PaymentStatus from, ActorType actor, OffsetDateTime at) {
        histories.save(StatusHistory.create(payment, from, actor, at));
        if (payment.isClosed()) {
            events.publishClosed(mapper.toResult(
                    payment,
                    items.findByPaymentIdAndTenantIdOrderByItemSeq(payment.getPaymentId(), payment.getTenantId())));
        }
    }
}
