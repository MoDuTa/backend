package com.moduta.payment.application.reconciliation;

import static com.moduta.payment.application.reconciliation.GetDailyRefundSummary.MIN_MILEAGE_RESTORE_AMOUNT;

import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.payment.application.reconciliation.dto.DailyRefundResult;
import com.moduta.payment.application.reconciliation.dto.ListDailyRefundsCommand;
import com.moduta.payment.application.reconciliation.mapper.ReconciliationResultMapper;
import com.moduta.payment.domain.PagePosition;
import com.moduta.payment.domain.QueryPeriod;
import com.moduta.payment.domain.refund.RefundReadRepository;
import com.moduta.payment.domain.refund.RefundReadRepository.CompletedRefund;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-09 월 대사·환불 대조 자료 제공 가운데 하루 환불 목록. {@link GetDailyRefundSummary}가 센 환불을 한 건씩 답한다. */
@Service
@RequiredArgsConstructor
public class ListDailyRefunds {

    private final RefundReadRepository refunds;
    private final CursorCodec cursors;
    private final ReconciliationResultMapper mapper;

    /** 다음 쪽 키는 이미 커서로 바꾼 값이다. */
    @Transactional(readOnly = true)
    public PageSlice<DailyRefundResult, String> execute(ListDailyRefundsCommand command) {
        QueryPeriod period = QueryPeriod.ofDate(command.getDate());
        Object[] conditions = {"API-PAY-14", command.getTenantId(), command.getDate()};
        PagePosition after = cursors.decode(command.getCursor(), PagePosition.class, conditions);
        PageSlice<CompletedRefund, PagePosition> page = PageSlice.of(
                refunds.findCompleted(
                        command.getTenantId(), period, MIN_MILEAGE_RESTORE_AMOUNT, after, command.getSize() + 1),
                command.getSize(),
                refund -> new PagePosition(refund.completedAt(), refund.refundId()));
        return new PageSlice<>(
                page.items().stream().map(mapper::toDailyRefund).toList(),
                cursors.encode(page.nextKey(), conditions),
                page.size());
    }
}
