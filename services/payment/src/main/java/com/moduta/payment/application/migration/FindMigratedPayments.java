package com.moduta.payment.application.migration;

import com.moduta.common.core.error.BusinessException;
import com.moduta.payment.application.migration.dto.FindMigratedPaymentsResult;
import com.moduta.payment.application.migration.mapper.MigratedPaymentMapper;
import com.moduta.payment.domain.PaymentErrorCode;
import com.moduta.payment.domain.migration.MigratedPayment;
import com.moduta.payment.domain.migration.MigratedPaymentOutcome;
import com.moduta.payment.domain.migration.MigratedPaymentRepository;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-10 기존 서비스 결제 저장 가운데 저장 결과 조회. 아무것도 저장하지 않는다. */
@Service
@RequiredArgsConstructor
public class FindMigratedPayments {

    /** 한 번에 묻는 상한(안) */
    private static final int MAX_IDS = 100;

    private final MigratedPaymentRepository payments;
    private final MigratedPaymentMapper mapper;

    /** 물은 순서대로 답한다. 다른 지자체의 번호도 '없음'이다. */
    @Transactional(readOnly = true)
    public List<FindMigratedPaymentsResult> execute(String tenantId, List<String> reflectRequestIds) {
        if (reflectRequestIds.size() > MAX_IDS) {
            throw new BusinessException(PaymentErrorCode.PAY_TOO_MANY_IDS);
        }
        Map<String, MigratedPayment> found =
                payments.findByTenantIdAndReflectRequestIdIn(tenantId, reflectRequestIds).stream()
                        .collect(Collectors.toMap(MigratedPayment::getReflectRequestId, Function.identity()));
        return reflectRequestIds.stream()
                .map(requestId -> {
                    MigratedPayment saved = found.get(requestId);
                    return saved == null
                            ? new FindMigratedPaymentsResult(requestId, MigratedPaymentOutcome.NONE, null)
                            : new FindMigratedPaymentsResult(
                                    requestId, MigratedPaymentOutcome.SAVED, mapper.toResult(saved));
                })
                .toList();
    }
}
