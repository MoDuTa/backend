package com.moduta.fieldops.domain.judgment;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-FOP-09 대여소 일반 재배치 판단 결과(R-FOP-04). */
public record StockJudgmentResult(
        AppliedRule appliedRule,
        @Nullable RuleReason ruleReason,
        Direction direction,
        boolean urgent,
        @Nullable Integer priority,
        int requiredQty,
        int additionalQty,
        int excessQty,
        boolean cancelUnstartedDeploy,
        boolean cancelUnstartedCollect,
        List<Integer> splitQuantities) {

    public enum AppliedRule {
        AI_TARGET,
        LEGACY_RULE,
        HOLD
    }

    public enum RuleReason {
        TARGET_MISSING,
        TARGET_EXPIRED,
        TARGET_INVALID,
        POLICY_UNAPPLIED,
        BASIS_MISSING,
        BASIS_EXPIRED
    }

    public enum Direction {
        DEPLOY,
        COLLECT,
        NONE
    }
}
