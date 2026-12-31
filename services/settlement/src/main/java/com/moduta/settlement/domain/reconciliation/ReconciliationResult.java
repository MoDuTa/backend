package com.moduta.settlement.domain.reconciliation;

import com.moduta.settlement.domain.monthly.HoldReason;
import com.moduta.settlement.domain.monthly.MonthlyTotals;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 지자체·정산월을 하루 동안 payment와 비교한 결과 하나(ERD 3.7). 운영 확인용이고 판정에는 쓰지 않는다. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ReconciliationResult {
    private final String tenantId;
    private final LocalDate settlementMonth;

    /** 비교한 날(한국 시간) */
    private final LocalDate runDate;

    private final ReconciliationOutcome outcome;
    private final @Nullable HoldReason holdReason;

    /** 이번에 비교한 횟수. 답을 받지 못해 다시 부른 것도 센다 */
    private final int compareCount;

    /** payment가 답한 합계. 받지 못했으면 없다 */
    private final @Nullable MonthlyTotals paymentTotals;

    private final int filledCollectCount;
    private final int filledRefundCount;
    private final OffsetDateTime comparedAt;
}
