package com.moduta.payment.application.reconciliation;

import com.moduta.payment.application.reconciliation.dto.MonthlySummaryResult;
import com.moduta.payment.application.reconciliation.mapper.ReconciliationResultMapper;
import com.moduta.payment.domain.QueryPeriod;
import com.moduta.payment.domain.payment.PaymentReadRepository;
import com.moduta.payment.domain.refund.RefundReadRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-09 월 대사·환불 대조 자료 제공 가운데 월 합계. 거래가 없으면 모두 0이다. */
@Service
@RequiredArgsConstructor
public class GetMonthlySummary {

    private final PaymentReadRepository payments;
    private final RefundReadRepository refunds;
    private final ReconciliationResultMapper mapper;

    @Transactional(readOnly = true)
    public MonthlySummaryResult execute(String tenantId, String month) {
        QueryPeriod period = QueryPeriod.ofMonth(month);
        return mapper.toMonthlySummary(
                tenantId,
                month,
                payments.sumSucceededItems(tenantId, period),
                refunds.sumCompleted(tenantId, period, 0));
    }
}
