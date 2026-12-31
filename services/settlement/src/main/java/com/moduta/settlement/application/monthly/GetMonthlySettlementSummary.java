package com.moduta.settlement.application.monthly;

import com.moduta.settlement.application.monthly.dto.GetMonthlySettlementSummaryCommand;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementSummaryResult;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementSummaryResult.ByStatus;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementSummaryResult.Total;
import com.moduta.settlement.application.monthly.mapper.MonthlySettlementResultMapper;
import com.moduta.settlement.domain.monthly.MonthRange;
import com.moduta.settlement.domain.monthly.MonthlySettlementFilter;
import com.moduta.settlement.domain.monthly.MonthlySettlementReadRepository;
import com.moduta.settlement.domain.monthly.MonthlySettlementReadRepository.StatusTotal;
import com.moduta.settlement.domain.monthly.SettlementStatus;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-SET-02 중앙 지자체별 월 정산 조회 가운데 합계. 목록의 쪽과 관계없이 조건 전체를 더한다. */
@Service
@RequiredArgsConstructor
public class GetMonthlySettlementSummary {

    private final MonthlySettlementReadRepository months;
    private final MonthlySettlementResultMapper mapper;

    @Transactional(readOnly = true)
    public MonthlySettlementSummaryResult execute(GetMonthlySettlementSummaryCommand command) {
        MonthRange range = MonthRange.of(command.getFromMonth(), command.getToMonth());
        Map<SettlementStatus, StatusTotal> totals =
                months.sumByStatus(new MonthlySettlementFilter(range, command.getTenantId(), command.getStatus()));
        List<ByStatus> byStatus = Stream.of(SettlementStatus.OPEN, SettlementStatus.HOLD, SettlementStatus.CLOSED)
                .map(status -> mapper.toByStatus(totals.getOrDefault(status, new StatusTotal(status, 0, 0, 0, 0))))
                .toList();
        return MonthlySettlementSummaryResult.builder()
                .fromMonth(range.from())
                .toMonth(range.to())
                .byStatus(byStatus)
                .total(Total.builder()
                        .count(byStatus.stream().mapToLong(ByStatus::getCount).sum())
                        .netCardAmount(byStatus.stream()
                                .mapToLong(ByStatus::getNetCardAmount)
                                .sum())
                        .netMileageAmount(byStatus.stream()
                                .mapToLong(ByStatus::getNetMileageAmount)
                                .sum())
                        .settlementAmount(byStatus.stream()
                                .mapToLong(ByStatus::getSettlementAmount)
                                .sum())
                        .build())
                .build();
    }
}
