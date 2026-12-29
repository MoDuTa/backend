package com.moduta.payment.application.refund;

import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.payment.application.refund.dto.ListTenantRefundsCommand;
import com.moduta.payment.application.refund.dto.TenantRefundResult;
import com.moduta.payment.application.refund.mapper.TenantRefundResultMapper;
import com.moduta.payment.domain.PagePosition;
import com.moduta.payment.domain.QueryPeriod;
import com.moduta.payment.domain.refund.RefundReadRepository;
import com.moduta.payment.domain.refund.RefundReadRepository.TenantRefund;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-04 지자체 결제 내역 조회 가운데 환불 목록. 관리자의 소속 지자체 환불만 답한다(R-PAY-05). */
@Service
@RequiredArgsConstructor
public class ListTenantRefunds {

    private final RefundReadRepository refunds;
    private final CursorCodec cursors;
    private final TenantRefundResultMapper mapper;

    /** 다음 쪽 키는 이미 커서로 바꾼 값이다. */
    @Transactional(readOnly = true)
    public PageSlice<TenantRefundResult, String> execute(ListTenantRefundsCommand command) {
        QueryPeriod period = QueryPeriod.ofDates(command.getFrom(), command.getTo());
        Object[] conditions = {"API-PAY-05", command.getTenantId(), command.getFrom(), command.getTo()};
        PagePosition after = cursors.decode(command.getCursor(), PagePosition.class, conditions);
        PageSlice<TenantRefund, PagePosition> page = PageSlice.of(
                refunds.findTenantRefunds(command.getTenantId(), period, after, command.getSize() + 1),
                command.getSize(),
                refund -> new PagePosition(refund.acceptedAt(), refund.refundId()));
        return new PageSlice<>(
                page.items().stream().map(mapper::toResult).toList(),
                cursors.encode(page.nextKey(), conditions),
                page.size());
    }
}
