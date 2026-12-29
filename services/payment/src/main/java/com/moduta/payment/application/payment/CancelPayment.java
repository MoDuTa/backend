package com.moduta.payment.application.payment;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.log.LogContext;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.payment.application.payment.dto.MyPaymentResult;
import com.moduta.payment.application.payment.mapper.PaymentResultMapper;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.history.ActorType;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentRepository;
import com.moduta.payment.domain.payment.PaymentStatus;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-02 결제 화면 취소. 결제 대기만 취소한다. */
@Service
@RequiredArgsConstructor
public class CancelPayment {

    private final PaymentRepository payments;
    private final PaymentStatusRecorder recorder;
    private final PaymentResultMapper mapper;
    private final DatabaseTime databaseTime;

    /** 마일리지 보류의 답을 기다리는 승인 요청이 있어도 취소된다. 그 요청은 답을 받은 뒤 결제가 끝난 것을 보고 멈춘다. */
    @Transactional
    public MyPaymentResult execute(String paymentId, String userId) {
        LogContext.businessId(paymentId);
        Payment payment = payments.findByPaymentIdAndUserIdForUpdate(paymentId, userId)
                .orElseThrow(() -> new BusinessException(PaymentErrorCode.PAY_PAYMENT_NOT_FOUND));
        if (payment.getStatus() == PaymentStatus.APPROVING) {
            throw new BusinessException(PaymentErrorCode.PAY_APPROVAL_IN_PROGRESS);
        }
        if (payment.isPending()) {
            OffsetDateTime now =
                    databaseTime.now().truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
            payment.cancel(now);
            recorder.record(payment, PaymentStatus.PENDING, ActorType.CITIZEN, now);
        }
        return mapper.toMyResult(payment);
    }
}
