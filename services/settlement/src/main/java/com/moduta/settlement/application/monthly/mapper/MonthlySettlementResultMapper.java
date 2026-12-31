package com.moduta.settlement.application.monthly.mapper;

import com.moduta.settlement.application.monthly.dto.ItemTotalResult;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementResult;
import com.moduta.settlement.application.monthly.dto.MonthlySettlementSummaryResult;
import com.moduta.settlement.application.monthly.dto.TenantMonthlySettlementResult;
import com.moduta.settlement.domain.ItemType;
import com.moduta.settlement.domain.monthly.MonthlySettlement;
import com.moduta.settlement.domain.monthly.MonthlySettlementReadRepository.StatusTotal;
import com.moduta.settlement.domain.monthly.MonthlyTotals;
import java.time.LocalDate;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;
import org.mapstruct.NullValueCheckStrategy;
import org.mapstruct.NullValueMappingStrategy;

/** 월 정산을 조회 결과로 바꾼다. 순금액은 합계에서 구한다. */
@Mapper(
        nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT,
        nullValueCheckStrategy = NullValueCheckStrategy.ALWAYS)
public interface MonthlySettlementResultMapper {

    @Mapping(target = ".", source = "month.totals")
    @Mapping(target = "hasTransactions", constant = "true")
    @Mapping(target = "netCardAmount", expression = "java(month.totals().netCardAmount())")
    @Mapping(target = "netMileageAmount", expression = "java(month.totals().netMileageAmount())")
    @Mapping(target = "settlementAmount", expression = "java(month.totals().settlementAmount())")
    TenantMonthlySettlementResult toTenantResult(MonthlySettlement month, List<ItemTotalResult> itemTotals);

    @Mapping(target = ".", source = "month.totals")
    @Mapping(target = "netCardAmount", expression = "java(month.totals().netCardAmount())")
    @Mapping(target = "netMileageAmount", expression = "java(month.totals().netMileageAmount())")
    @Mapping(target = "settlementAmount", expression = "java(month.totals().settlementAmount())")
    MonthlySettlementResult toResult(MonthlySettlement month);

    ItemTotalResult toItemTotal(ItemType itemType, MonthlyTotals totals);

    MonthlySettlementSummaryResult.ByStatus toByStatus(StatusTotal total);

    /** 거래가 없는 달(F-SET-01 A1) */
    default TenantMonthlySettlementResult toEmptyMonth(String tenantId, LocalDate settlementMonth) {
        return TenantMonthlySettlementResult.builder()
                .tenantId(tenantId)
                .settlementMonth(settlementMonth)
                .hasTransactions(false)
                .itemTotals(List.of())
                .build();
    }
}
