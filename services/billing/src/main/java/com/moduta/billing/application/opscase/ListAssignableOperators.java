package com.moduta.billing.application.opscase;

import com.moduta.billing.application.opscase.dto.OperatorCursor;
import com.moduta.billing.application.opscase.dto.OperatorResult;
import com.moduta.billing.application.opscase.mapper.CaseResultMapper;
import com.moduta.billing.domain.opscase.AssignableOperator;
import com.moduta.billing.domain.opscase.BillingOperatorRepository;
import com.moduta.common.core.response.PageSlice;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-21 미결 결제·환불 상태 확인(수동 확인 배정, API-BIL-26). 사용 중이고 차단되지 않은 담당 계정을 사본에서 읽는다(D-BIL-52). */
@Service
@RequiredArgsConstructor
public class ListAssignableOperators {

    private final BillingOperatorRepository operators;
    private final CaseResultMapper mapper;

    @Transactional(readOnly = true)
    public PageSlice<OperatorResult, OperatorCursor> execute(@Nullable OperatorCursor after, int size) {
        return PageSlice.of(
                        operators.findAssignable(after == null ? null : after.accountId(), size + 1),
                        size,
                        (AssignableOperator operator) -> new OperatorCursor(operator.accountId()))
                .map(mapper::toOperator);
    }
}
