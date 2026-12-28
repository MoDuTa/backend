package com.moduta.payment.application.payment;

import com.moduta.common.core.error.BusinessException;
import com.moduta.payment.application.payment.dto.MyPaymentResult;
import com.moduta.payment.application.payment.mapper.PaymentResultMapper;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.PaymentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-08 결제 상태 조회 가운데 시민의 본인 결제 한 건. */
@Service
@RequiredArgsConstructor
public class GetMyPayment {

    private final PaymentRepository payments;
    private final PaymentResultMapper mapper;

    @Transactional(readOnly = true)
    public MyPaymentResult execute(String paymentId, String userId) {
        return payments.findByPaymentIdAndUserId(paymentId, userId)
                .map(mapper::toMyResult)
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.PAY_PAYMENT_NOT_FOUND));
    }
}
