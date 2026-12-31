package com.moduta.billing.application.opscase;

import com.moduta.billing.application.opscase.dto.CaseCursor;
import com.moduta.billing.application.opscase.dto.CaseSummaryResult;
import com.moduta.billing.application.opscase.dto.ListMyCasesQuery;
import com.moduta.billing.application.opscase.mapper.CaseResultMapper;
import com.moduta.billing.domain.opscase.BillingOperator;
import com.moduta.billing.domain.opscase.ManualCheckCaseRepository;
import com.moduta.common.core.response.PageSlice;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-21 미결 결제·환불 상태 확인(API-BIL-16). 담당자가 본인에게 배정된 열린 건을 본다. */
@Service
@RequiredArgsConstructor
public class ListMyCases {

    private final OperatorAccess access;
    private final ManualCheckCaseRepository cases;
    private final CaseResultMapper mapper;

    @Transactional(readOnly = true)
    public PageSlice<CaseSummaryResult, CaseCursor> execute(ListMyCasesQuery query) {
        BillingOperator operator = access.require(query.getOperatorId(), query.getLoginVersion());
        return PageSlice.of(
                        cases.findOpenOf(
                                operator.accountId(), ListCases.toPosition(query.getAfter()), query.getSize() + 1),
                        query.getSize(),
                        ListCases::toCursor)
                .map(mapper::toSummary);
    }
}
