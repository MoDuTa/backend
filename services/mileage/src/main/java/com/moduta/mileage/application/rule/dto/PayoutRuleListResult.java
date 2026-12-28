package com.moduta.mileage.application.rule.dto;

import java.util.List;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-MIL-01 현재 유효 지급 기준과 변경 이력 조회 결과. */
@Getter
@Builder
public class PayoutRuleListResult {
    private final PayoutRuleResult current;
    private final List<PayoutRuleResult> history;
    private final @Nullable String nextCursor;
    private final int size;
}
