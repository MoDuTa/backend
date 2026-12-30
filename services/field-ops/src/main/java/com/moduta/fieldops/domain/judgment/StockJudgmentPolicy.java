package com.moduta.fieldops.domain.judgment;

import com.moduta.fieldops.domain.judgment.StockJudgmentInput.StockBasis;
import com.moduta.fieldops.domain.judgment.StockJudgmentInput.TruckTargetSnapshot;
import com.moduta.fieldops.domain.judgment.StockJudgmentResult.AppliedRule;
import com.moduta.fieldops.domain.judgment.StockJudgmentResult.Direction;
import com.moduta.fieldops.domain.judgment.StockJudgmentResult.RuleReason;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** F-FOP-09 대여소 일반 재배치 판단표(R-FOP-04)와 5대 단위 분할 계산기(D-FOP-03). */
public final class StockJudgmentPolicy {
    /** 기존 규칙 신규 후보 임계치(안): min - 3 이하, max + 3 이상. */
    public static final int LEGACY_THRESHOLD = 3;

    /** 대형 대여소 수량 분할 단위(안): 5대 단위(잔여 1~4대는 1개 노드). */
    public static final int SPLIT_UNIT = 5;

    /** 포화 긴급 기준(D-FOP-03): 수용량(거치대 수)의 400% 이상. */
    public static final int URGENT_SATURATION_MULTIPLIER = 4;

    public static final int PRIORITY_URGENT = 1;
    public static final int PRIORITY_NORMAL = 3;

    private StockJudgmentPolicy() {}

    public static StockJudgmentResult judge(StockJudgmentInput input) {
        StockBasis basis = input.basis();
        OffsetDateTime now = input.now();
        if (basis == null) {
            return hold(RuleReason.BASIS_MISSING);
        }
        if (now.isBefore(basis.windowStart()) || !now.isBefore(basis.windowEnd())) {
            return hold(RuleReason.BASIS_EXPIRED);
        }

        boolean depleted = input.availableCount() == 0 && basis.targetQty() > 0;
        boolean saturated = input.rackCount() > 0
                && (long) input.availableCount() >= (long) input.rackCount() * URGENT_SATURATION_MULTIPLIER
                && input.availableCount() > basis.targetQty();

        if (!basis.policyApplied()) {
            return judgeLegacy(input, basis, RuleReason.POLICY_UNAPPLIED, depleted, saturated);
        }

        TruckTargetSnapshot target = input.target();
        if (target == null
                || !basis.aiPlanId().equals(target.aiPlanId())
                || target.policySeq() < input.centerLastPolicySeq()) {
            return judgeLegacy(input, basis, RuleReason.TARGET_MISSING, depleted, saturated);
        }
        if (now.isBefore(target.validFrom()) || !now.isBefore(target.validUntil())) {
            return judgeLegacy(input, basis, RuleReason.TARGET_EXPIRED, depleted, saturated);
        }

        Direction targetDirection = parseTargetDirection(target, basis);
        if (targetDirection == null) {
            return judgeLegacy(input, basis, RuleReason.TARGET_INVALID, depleted, saturated);
        }

        return judgeAiTarget(input, basis, targetDirection, target.targetStock(), depleted, saturated);
    }

    public static List<Integer> split(int quantity) {
        if (quantity < 0) {
            throw new IllegalArgumentException("quantity must be >= 0");
        }
        if (quantity == 0) {
            return List.of();
        }
        List<Integer> chunks = new ArrayList<>();
        int remaining = quantity;
        while (remaining > SPLIT_UNIT) {
            chunks.add(SPLIT_UNIT);
            remaining -= SPLIT_UNIT;
        }
        chunks.add(remaining);
        return List.copyOf(chunks);
    }

    private static StockJudgmentResult judgeAiTarget(
            StockJudgmentInput input,
            StockBasis basis,
            Direction targetDirection,
            @Nullable Integer targetStock,
            boolean depleted,
            boolean saturated) {
        int available = input.availableCount();

        if (targetDirection == Direction.DEPLOY && targetStock != null) {
            int required = Math.max(0, targetStock - available);
            if (required > 0) {
                return work(
                        AppliedRule.AI_TARGET, null, Direction.DEPLOY, depleted, required, input.pendingDeployQty());
            }
            if (depleted) {
                return work(
                        AppliedRule.AI_TARGET,
                        null,
                        Direction.DEPLOY,
                        true,
                        basis.targetQty(),
                        input.pendingDeployQty());
            }
            if (saturated) {
                return work(
                        AppliedRule.AI_TARGET,
                        null,
                        Direction.COLLECT,
                        true,
                        available - basis.targetQty(),
                        input.pendingCollectQty());
            }
            return noWork(AppliedRule.AI_TARGET, null, true, true);
        }

        if (targetDirection == Direction.COLLECT && targetStock != null) {
            int required = Math.max(0, available - targetStock);
            if (required > 0) {
                return work(
                        AppliedRule.AI_TARGET, null, Direction.COLLECT, saturated, required, input.pendingCollectQty());
            }
            if (saturated) {
                return work(
                        AppliedRule.AI_TARGET,
                        null,
                        Direction.COLLECT,
                        true,
                        available - basis.targetQty(),
                        input.pendingCollectQty());
            }
            if (depleted) {
                return work(
                        AppliedRule.AI_TARGET,
                        null,
                        Direction.DEPLOY,
                        true,
                        basis.targetQty(),
                        input.pendingDeployQty());
            }
            return noWork(AppliedRule.AI_TARGET, null, true, true);
        }

        // 유효한 NONE: 일반 작업은 해제하되 완전 고갈·포화 긴급은 적정 수량 기준으로 유지
        if (depleted) {
            return work(
                    AppliedRule.AI_TARGET, null, Direction.DEPLOY, true, basis.targetQty(), input.pendingDeployQty());
        }
        if (saturated) {
            return work(
                    AppliedRule.AI_TARGET,
                    null,
                    Direction.COLLECT,
                    true,
                    available - basis.targetQty(),
                    input.pendingCollectQty());
        }
        return noWork(AppliedRule.AI_TARGET, null, true, true);
    }

    private static StockJudgmentResult judgeLegacy(
            StockJudgmentInput input, StockBasis basis, RuleReason reason, boolean depleted, boolean saturated) {
        int available = input.availableCount();

        if (depleted) {
            return work(
                    AppliedRule.LEGACY_RULE,
                    reason,
                    Direction.DEPLOY,
                    true,
                    basis.targetQty(),
                    input.pendingDeployQty());
        }
        if (saturated) {
            return work(
                    AppliedRule.LEGACY_RULE,
                    reason,
                    Direction.COLLECT,
                    true,
                    available - basis.targetQty(),
                    input.pendingCollectQty());
        }

        if (available <= basis.minQty() - LEGACY_THRESHOLD) {
            int required = Math.max(1, basis.targetQty() - available);
            return work(AppliedRule.LEGACY_RULE, reason, Direction.DEPLOY, false, required, input.pendingDeployQty());
        }
        if (available >= basis.maxQty() + LEGACY_THRESHOLD) {
            int required = Math.max(1, available - basis.targetQty());
            return work(AppliedRule.LEGACY_RULE, reason, Direction.COLLECT, false, required, input.pendingCollectQty());
        }

        // 완충 구간(min-2..min-1): 반대 방향(수거) 미착수 작업은 해제하고, 기존 배치 작업이 있으면 권장 수량 최신화
        if (available < basis.minQty()) {
            if (input.pendingDeployQty() > 0) {
                int required = Math.max(1, basis.targetQty() - available);
                int excess = Math.max(0, input.pendingDeployQty() - required);
                return new StockJudgmentResult(
                        AppliedRule.LEGACY_RULE,
                        reason,
                        Direction.DEPLOY,
                        false,
                        PRIORITY_NORMAL,
                        required,
                        0,
                        excess,
                        false,
                        true,
                        List.of());
            }
            return noWork(AppliedRule.LEGACY_RULE, reason, false, true);
        }

        // 완충 구간(max+1..max+2): 반대 방향(배치) 미착수 작업은 해제하고, 기존 수거 작업이 있으면 권장 수량 최신화
        if (available > basis.maxQty()) {
            if (input.pendingCollectQty() > 0) {
                int required = Math.max(1, available - basis.targetQty());
                int excess = Math.max(0, input.pendingCollectQty() - required);
                return new StockJudgmentResult(
                        AppliedRule.LEGACY_RULE,
                        reason,
                        Direction.COLLECT,
                        false,
                        PRIORITY_NORMAL,
                        required,
                        0,
                        excess,
                        true,
                        false,
                        List.of());
            }
            return noWork(AppliedRule.LEGACY_RULE, reason, true, false);
        }

        // min~max 정상 범위 진입: 양방향 미착수 일반 작업 모두 해제
        return noWork(AppliedRule.LEGACY_RULE, reason, true, true);
    }

    private static @Nullable Direction parseTargetDirection(TruckTargetSnapshot target, StockBasis basis) {
        String raw = target.direction();
        Integer stock = target.targetStock();
        if ("DEPLOY".equals(raw)) {
            return stock != null && stock >= basis.minQty() && stock <= basis.targetQty() ? Direction.DEPLOY : null;
        }
        if ("COLLECT".equals(raw)) {
            return stock != null && stock >= basis.targetQty() && stock <= basis.maxQty() ? Direction.COLLECT : null;
        }
        if ("NONE".equals(raw)) {
            return stock == null ? Direction.NONE : null;
        }
        return null;
    }

    private static StockJudgmentResult work(
            AppliedRule rule,
            @Nullable RuleReason reason,
            Direction direction,
            boolean urgent,
            int requiredQty,
            int pendingSameDirection) {
        int additionalQty = Math.max(0, requiredQty - pendingSameDirection);
        int excessQty = Math.max(0, pendingSameDirection - requiredQty);
        int priority = urgent ? PRIORITY_URGENT : PRIORITY_NORMAL;
        boolean cancelDeploy = direction == Direction.COLLECT;
        boolean cancelCollect = direction == Direction.DEPLOY;
        return new StockJudgmentResult(
                rule,
                reason,
                direction,
                urgent,
                priority,
                requiredQty,
                additionalQty,
                excessQty,
                cancelDeploy,
                cancelCollect,
                split(additionalQty));
    }

    private static StockJudgmentResult noWork(
            AppliedRule rule,
            @Nullable RuleReason reason,
            boolean cancelUnstartedDeploy,
            boolean cancelUnstartedCollect) {
        return new StockJudgmentResult(
                rule,
                reason,
                Direction.NONE,
                false,
                null,
                0,
                0,
                0,
                cancelUnstartedDeploy,
                cancelUnstartedCollect,
                List.of());
    }

    private static StockJudgmentResult hold(RuleReason reason) {
        return new StockJudgmentResult(
                AppliedRule.HOLD, reason, Direction.NONE, false, null, 0, 0, 0, false, false, List.of());
    }
}
