package com.moduta.payment.application.payment;

import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.payment.application.payment.dto.ListTenantPaymentsCommand;
import com.moduta.payment.application.payment.dto.TenantPaymentResult;
import com.moduta.payment.application.payment.mapper.TenantPaymentResultMapper;
import com.moduta.payment.domain.PagePosition;
import com.moduta.payment.domain.QueryPeriod;
import com.moduta.payment.domain.payment.PaymentReadRepository;
import com.moduta.payment.domain.payment.PaymentReadRepository.TenantPayment;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PAY-04 지자체 결제 내역 조회 가운데 결제 목록. 관리자의 소속 지자체 결제만 답한다(R-PAY-05). */
@Service
@RequiredArgsConstructor
public class ListTenantPayments {

    private final PaymentReadRepository payments;
    private final CursorCodec cursors;
    private final TenantPaymentResultMapper mapper;

    /** 다음 쪽 키는 이미 커서로 바꾼 값이다. */
    @Transactional(readOnly = true)
    public PageSlice<TenantPaymentResult, String> execute(ListTenantPaymentsCommand command) {
        QueryPeriod period = QueryPeriod.ofDates(command.getFrom(), command.getTo());
        @Nullable
        Object[] conditions = {
            "API-PAY-04",
            command.getTenantId(),
            command.getFrom(),
            command.getTo(),
            command.getStatus(),
            command.getSourceType()
        };
        PagePosition after = cursors.decode(command.getCursor(), PagePosition.class, conditions);
        PageSlice<TenantPayment, PagePosition> page = PageSlice.of(
                payments.findTenantPayments(
                        command.getTenantId(),
                        period,
                        command.getStatus(),
                        command.getSourceType(),
                        after,
                        command.getSize() + 1),
                command.getSize(),
                payment -> new PagePosition(payment.createdAt(), payment.paymentId()));
        return new PageSlice<>(
                page.items().stream().map(mapper::toResult).toList(),
                cursors.encode(page.nextKey(), conditions),
                page.size());
    }
}
