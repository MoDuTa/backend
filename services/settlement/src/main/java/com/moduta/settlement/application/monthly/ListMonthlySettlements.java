package com.moduta.settlement.application.monthly;

import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.settlement.application.monthly.dto.ListMonthlySettlementsCommand;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementResult;
import com.moduta.settlement.application.monthly.mapper.MonthlySettlementResultMapper;
import com.moduta.settlement.domain.monthly.MonthRange;
import com.moduta.settlement.domain.monthly.MonthlySettlement;
import com.moduta.settlement.domain.monthly.MonthlySettlementFilter;
import com.moduta.settlement.domain.monthly.MonthlySettlementPosition;
import com.moduta.settlement.domain.monthly.MonthlySettlementReadRepository;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SET-02 중앙 지자체별 월 정산 조회 가운데 목록. 월 정산이 있는 지자체와 달만 답한다. */
@Service
@RequiredArgsConstructor
public class ListMonthlySettlements {

    private final MonthlySettlementReadRepository months;
    private final CursorCodec cursors;
    private final MonthlySettlementResultMapper mapper;

    /** 다음 쪽 키는 이미 커서로 바꾼 값이다. */
    @Transactional(readOnly = true)
    public PageSlice<MonthlySettlementResult, String> execute(ListMonthlySettlementsCommand command) {
        MonthRange range = MonthRange.of(command.getFromMonth(), command.getToMonth());
        @Nullable
        Object[] conditions = {
            "API-SET-02",
            command.getFromMonth(),
            command.getToMonth(),
            command.getTenantId(),
            command.getStatus(),
            command.getSize()
        };
        MonthlySettlementPosition after =
                cursors.decode(command.getCursor(), MonthlySettlementPosition.class, conditions);
        PageSlice<MonthlySettlement, MonthlySettlementPosition> page = PageSlice.of(
                months.findPage(
                        new MonthlySettlementFilter(range, command.getTenantId(), command.getStatus()),
                        after,
                        command.getSize() + 1),
                command.getSize(),
                month -> new MonthlySettlementPosition(month.settlementMonth(), month.tenantId()));
        return new PageSlice<>(
                page.items().stream().map(mapper::toResult).toList(),
                cursors.encode(page.nextKey(), conditions),
                page.size());
    }
}
