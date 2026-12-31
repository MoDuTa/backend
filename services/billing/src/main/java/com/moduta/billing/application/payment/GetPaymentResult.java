package com.moduta.billing.application.payment;

import com.moduta.billing.application.payment.dto.GetPaymentResultQuery;
import com.moduta.billing.application.payment.dto.PaymentResult;
import com.moduta.billing.application.payment.mapper.PaymentResultMapper;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.billing.domain.arrears.ArrearsPayment;
import com.moduta.billing.domain.arrears.ArrearsPaymentRepository;
import com.moduta.billing.domain.arrears.ArrearsPaymentStatus;
import com.moduta.billing.domain.member.Member;
import com.moduta.billing.domain.member.MemberRepository;
import com.moduta.billing.domain.pass.OrderWithPass;
import com.moduta.billing.domain.pass.PurchaseOrderRepository;
import com.moduta.common.core.error.BusinessException;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-08 결제별 청구 반영 결과 조회. 그 시도에 저장된 결과만 답하고 payment를 부르지 않는다. */
@Service
@RequiredArgsConstructor
public class GetPaymentResult {

    private final PurchaseOrderRepository orders;
    private final ArrearsPaymentRepository arrearsPayments;
    private final MemberRepository members;
    private final PaymentResultMapper mapper;

    /** 반영 상태와 대여 제한을 한 시점의 값으로 답한다. 따로 읽으면 납부를 반영했는데 제한이 남은 것처럼 보일 수 있다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public PaymentResult execute(GetPaymentResultQuery query) {
        return findOrder(query)
                .map(found -> mapper.toOrderResult(
                        found.order(),
                        new PaymentResultMapper.Issuance(found.passId(), isRentalRestricted(query.getUserId()))))
                .or(() -> findArrearsPayment(query).map(this::toResult))
                .orElseThrow(() -> new BusinessException(BillingErrorCode.BIL_ATTEMPT_NOT_FOUND));
    }

    /** 다른 회원의 번호인지는 드러내지 않는다. */
    private Optional<OrderWithPass> findOrder(GetPaymentResultQuery query) {
        Optional<OrderWithPass> found = Optional.empty();
        if (query.getOrderId() != null) {
            found = orders.findWithPass(query.getOrderId());
        } else if (query.getPaymentId() != null) {
            found = orders.findWithPassByPaymentId(query.getPaymentId());
        }
        return found.filter(one -> one.order().getUserId().equals(query.getUserId()));
    }

    private Optional<ArrearsPayment> findArrearsPayment(GetPaymentResultQuery query) {
        Optional<ArrearsPayment> found = Optional.empty();
        if (query.getArrearsPaymentId() != null) {
            found = arrearsPayments.findById(query.getArrearsPaymentId());
        } else if (query.getPaymentId() != null) {
            found = arrearsPayments.findByPaymentId(query.getPaymentId());
        }
        return found.filter(one -> one.getUserId().equals(query.getUserId()));
    }

    /** 결제에 담은 미납은 모두 납부로 반영하거나 하나도 반영하지 않는다. */
    private PaymentResult toResult(ArrearsPayment payment) {
        int paidCount = payment.getStatus() == ArrearsPaymentStatus.APPLIED
                ? arrearsPayments.findItems(payment.getRequestId()).size()
                : 0;
        return mapper.toArrearsResult(payment, paidCount, isRentalRestricted(payment.getUserId()));
    }

    private boolean isRentalRestricted(String userId) {
        return members.findById(userId).map(Member::hasUnpaid).orElse(false);
    }
}
