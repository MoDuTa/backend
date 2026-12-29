package com.moduta.payment.application.reconciliation;

import com.moduta.payment.application.reconciliation.dto.DailyRefundSummaryResult;
import com.moduta.payment.application.reconciliation.mapper.ReconciliationResultMapper;
import com.moduta.payment.domain.QueryPeriod;
import com.moduta.payment.domain.refund.RefundReadRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-09 월 대사·환불 대조 자료 제공 가운데 하루 환불 합계. 복구할 마일리지가 없는 환불은 세지 않는다. */
@Service
@RequiredArgsConstructor
public class GetDailyRefundSummary {

    /** mileage가 복구할 것이 있는 환불. 카드로만 돌려준 환불을 뺀다. */
    static final int MIN_MILEAGE_RESTORE_AMOUNT = 1;

    private final RefundReadRepository refunds;
    private final ReconciliationResultMapper mapper;

    @Transactional(readOnly = true)
    public DailyRefundSummaryResult execute(String tenantId, String date) {
        return mapper.toDailySummary(
                tenantId, date, refunds.sumCompleted(tenantId, QueryPeriod.ofDate(date), MIN_MILEAGE_RESTORE_AMOUNT));
    }
}
