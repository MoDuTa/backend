package com.moduta.payment.application.payment;

import com.moduta.common.core.error.BusinessException;
import com.moduta.payment.application.payment.dto.PaymentStatusResult;
import com.moduta.payment.application.payment.mapper.PaymentResultMapper;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.payment.Payment;
import com.moduta.payment.domain.payment.PaymentRepository;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-08 결제 상태 조회 가운데 mileage의 여러 건. */
@Service
@RequiredArgsConstructor
public class ListPaymentStatuses {

    /** 한 번에 묻는 상한(안) */
    private static final int MAX_IDS = 100;

    private final PaymentRepository payments;
    private final PaymentResultMapper mapper;

    /** 물은 순서대로 답한다. 겹친 번호는 한 번만, 없는 번호는 '없음'으로 답한다. */
    @Transactional(readOnly = true)
    public List<PaymentStatusResult> execute(List<String> paymentIds) {
        if (paymentIds.size() > MAX_IDS) {
            throw new BusinessException(PaymentErrorCode.PAY_TOO_MANY_IDS);
        }
        Set<String> distinctIds = new LinkedHashSet<>(paymentIds);
        Map<String, Payment> found = payments.findByPaymentIdIn(distinctIds).stream()
                .collect(Collectors.toMap(Payment::getPaymentId, Function.identity()));
        return distinctIds.stream()
                .map(paymentId -> {
                    Payment payment = found.get(paymentId);
                    return payment == null
                            ? PaymentStatusResult.builder().paymentId(paymentId).build()
                            : mapper.toStatusResult(payment);
                })
                .toList();
    }
}
