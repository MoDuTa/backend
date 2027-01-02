package com.moduta.payment.application.reconciliation;

import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.payment.application.reconciliation.dto.ListMonthlyRecordsCommand;
import com.moduta.payment.application.reconciliation.dto.MonthlyRecordResult;
import com.moduta.payment.application.reconciliation.mapper.ReconciliationResultMapper;
import com.moduta.payment.domain.PagePosition;
import com.moduta.payment.domain.QueryPeriod;
import com.moduta.payment.domain.payment.PaymentReadRepository;
import com.moduta.payment.domain.refund.RefundReadRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-09 월 대사·환불 대조 자료 제공 가운데 월 항목 목록. {@link GetMonthlySummary}가 센 거래를 한 건씩 답한다. */
@Service
@RequiredArgsConstructor
public class ListMonthlyRecords {

    private final PaymentReadRepository payments;
    private final RefundReadRepository refunds;
    private final CursorCodec cursors;
    private final ReconciliationResultMapper mapper;

    /** 다음 쪽 키는 이미 커서로 바꾼 값이다. */
    @Transactional(readOnly = true)
    public PageSlice<MonthlyRecordResult, String> execute(ListMonthlyRecordsCommand command) {
        QueryPeriod period = QueryPeriod.ofMonth(command.getMonth());
        Object[] conditions = {"API-PAY-12", command.getTenantId(), command.getMonth(), command.getRecordType()};
        PagePosition after = cursors.decode(command.getCursor(), PagePosition.class, conditions);
        PageSlice<MonthlyRecordResult, PagePosition> page = switch (command.getRecordType()) {
            case PAYMENT_ITEM -> findItems(command.getTenantId(), period, after, command.getSize());
            case REFUND -> findRefunds(command.getTenantId(), period, after, command.getSize());
        };
        return new PageSlice<>(page.items(), cursors.encode(page.nextKey(), conditions), page.size());
    }

    private PageSlice<MonthlyRecordResult, PagePosition> findItems(
            String tenantId, QueryPeriod period, @Nullable PagePosition after, int size) {
        return PageSlice.of(
                        payments.findSucceededItems(tenantId, period, after, size + 1),
                        size,
                        item -> new PagePosition(item.closedAt(), item.paymentItemId()))
                .map(mapper::toMonthlyRecord);
    }

    private PageSlice<MonthlyRecordResult, PagePosition> findRefunds(
            String tenantId, QueryPeriod period, @Nullable PagePosition after, int size) {
        return PageSlice.of(
                        refunds.findCompleted(tenantId, period, 0, after, size + 1),
                        size,
                        refund -> new PagePosition(refund.completedAt(), refund.refundId()))
                .map(mapper::toMonthlyRecord);
    }
}
