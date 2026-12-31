package com.moduta.settlement.application.monthly;

import com.moduta.settlement.application.monthly.dto.ItemTotalResult;
import com.moduta.settlement.application.monthly.dto.ListTenantMonthlySettlementsCommand;
import com.moduta.settlement.application.monthly.dto.TenantMonthlySettlementResult;
import com.moduta.settlement.application.monthly.mapper.MonthlySettlementResultMapper;
import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.monthly.MonthRange;
import com.moduta.settlement.domain.monthly.MonthlySettlement;
import com.moduta.settlement.domain.monthly.MonthlySettlementReadRepository;
import com.moduta.settlement.domain.monthly.MonthlySettlementReadRepository.ItemTotal;
import com.moduta.settlement.domain.monthly.MonthlyTotals;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-SET-01 지자체 정산 내역 조회. 관리자의 소속 지자체만 답하고, 거래가 없던 달도 0원으로 채운다. */
@Service
@RequiredArgsConstructor
public class ListTenantMonthlySettlements {

    private final MonthlySettlementReadRepository months;
    private final MonthlySettlementResultMapper mapper;

    /** 월 합계와 항목 종류별 합계를 나눠 읽으므로, 그사이 반영된 수납이 한쪽에만 보이지 않게 한 시점으로 읽는다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<TenantMonthlySettlementResult> execute(ListTenantMonthlySettlementsCommand command) {
        MonthRange range = MonthRange.of(command.getFromMonth(), command.getToMonth());
        String tenantId = command.getTenantId();
        Map<LocalDate, MonthlySettlement> saved = months.findAll(tenantId, range).stream()
                .collect(Collectors.toMap(MonthlySettlement::settlementMonth, Function.identity()));
        Map<LocalDate, List<ItemTotal>> itemTotals = months.findItemTotals(tenantId, range).stream()
                .collect(Collectors.groupingBy(ItemTotal::settlementMonth));
        return range.months().stream()
                .map(month -> {
                    MonthlySettlement settlement = saved.get(month);
                    return settlement == null
                            ? mapper.toEmptyMonth(tenantId, month)
                            : mapper.toTenantResult(
                                    settlement, toItemTotals(itemTotals.getOrDefault(month, List.of())));
                })
                .toList();
    }

    /** 그 달에 없던 종류는 0으로 채운다. */
    private List<ItemTotalResult> toItemTotals(List<ItemTotal> saved) {
        Map<ItemType, MonthlyTotals> byType =
                saved.stream().collect(Collectors.toMap(ItemTotal::itemType, ItemTotal::totals));
        return Stream.of(ItemType.PASS, ItemType.ARREARS)
                .map(type -> mapper.toItemTotal(type, byType.getOrDefault(type, MonthlyTotals.ZERO)))
                .toList();
    }
}
