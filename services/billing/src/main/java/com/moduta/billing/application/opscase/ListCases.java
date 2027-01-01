package com.moduta.billing.application.opscase;

import com.moduta.billing.application.opscase.dto.CaseCursor;
import com.moduta.billing.application.opscase.dto.CaseSummaryResult;
import com.moduta.billing.application.opscase.dto.ListCasesQuery;
import com.moduta.billing.application.opscase.mapper.CaseResultMapper;
import com.moduta.billing.domain.opscase.CasePosition;
import com.moduta.billing.domain.opscase.ManualCheckCase;
import com.moduta.billing.domain.opscase.ManualCheckCaseRepository;
import com.moduta.common.core.response.PageSlice;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-BIL-21 미결 결제·환불 상태 확인(수동 확인 배정, API-BIL-14). 중앙 MASTER가 배정할 건과 배정된 건을 본다. */
@Service
@RequiredArgsConstructor
public class ListCases {

    private final ManualCheckCaseRepository cases;
    private final CaseResultMapper mapper;

    @Transactional(readOnly = true)
    public PageSlice<CaseSummaryResult, CaseCursor> execute(ListCasesQuery query) {
        return PageSlice.of(
                        cases.findOpen(query.getAssignState(), toPosition(query.getAfter()), query.getSize() + 1),
                        query.getSize(),
                        ListCases::toCursor)
                .map(mapper::toSummary);
    }

    static @Nullable CasePosition toPosition(@Nullable CaseCursor cursor) {
        return cursor == null ? null : new CasePosition(cursor.openedAt(), cursor.caseId());
    }

    static CaseCursor toCursor(ManualCheckCase opsCase) {
        return new CaseCursor(opsCase.openedAt(), opsCase.caseId());
    }
}
