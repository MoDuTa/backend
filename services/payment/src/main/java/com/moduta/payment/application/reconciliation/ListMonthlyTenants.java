package com.moduta.payment.application.reconciliation;

import com.moduta.payment.application.reconciliation.dto.MonthlyTenantsResult;
import com.moduta.payment.domain.QueryPeriod;
import com.moduta.payment.domain.payment.PaymentReadRepository;
import com.moduta.payment.domain.refund.RefundReadRepository;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-09 월 대사·환불 대조 자료 제공 가운데 거래가 있는 지자체 목록. 성공한 결제나 완료된 환불이 있으면 넣는다. */
@Service
@RequiredArgsConstructor
public class ListMonthlyTenants {

    private final PaymentReadRepository payments;
    private final RefundReadRepository refunds;

    @Transactional(readOnly = true)
    public MonthlyTenantsResult execute(String month) {
        QueryPeriod period = QueryPeriod.ofMonth(month);
        List<String> tenantIds = Stream.concat(
                        payments.findTenantIdsWithSucceeded(period).stream(),
                        refunds.findTenantIdsWithCompleted(period).stream())
                .distinct()
                .sorted()
                .toList();
        return MonthlyTenantsResult.builder().month(month).tenantIds(tenantIds).build();
    }
}
