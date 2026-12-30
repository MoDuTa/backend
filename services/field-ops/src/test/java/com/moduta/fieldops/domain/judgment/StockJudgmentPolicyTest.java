package com.moduta.fieldops.domain.judgment;

import static org.assertj.core.api.Assertions.assertThat;

import com.moduta.fieldops.domain.judgment.StockJudgmentInput.StockBasis;
import com.moduta.fieldops.domain.judgment.StockJudgmentInput.TruckTargetSnapshot;
import com.moduta.fieldops.domain.judgment.StockJudgmentResult.AppliedRule;
import com.moduta.fieldops.domain.judgment.StockJudgmentResult.Direction;
import com.moduta.fieldops.domain.judgment.StockJudgmentResult.RuleReason;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** F-FOP-09 흐름 3, E4, E5, E7, R-FOP-04, D-FOP-03 재배치 판단표 및 5대 분할 단위 테스트. */
class StockJudgmentPolicyTest {
    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final long SEQ = 100L;
    private static final OffsetDateTime NOW = OffsetDateTime.of(2026, 12, 30, 10, 5, 0, 0, KST);
    private static final OffsetDateTime WIN_START = OffsetDateTime.of(2026, 12, 30, 10, 0, 0, 0, KST);
    private static final OffsetDateTime WIN_END = OffsetDateTime.of(2026, 12, 30, 12, 0, 0, 0, KST);
    private static final OffsetDateTime TGT_START = OffsetDateTime.of(2026, 12, 30, 10, 0, 0, 0, KST);
    private static final OffsetDateTime TGT_END = OffsetDateTime.of(2026, 12, 30, 10, 10, 0, 0, KST);

    private static StockBasis basis(int min, int target, int max, boolean policyApplied) {
        return new StockBasis("plan-1", min, target, max, policyApplied, WIN_START, WIN_END);
    }

    private static TruckTargetSnapshot target(String direction, Integer targetStock) {
        return new TruckTargetSnapshot("plan-1", SEQ, direction, targetStock, TGT_START, TGT_END);
    }

    @Test
    @DisplayName("F-FOP-09 흐름 3: AI DEPLOY 목표는 3대 임계치 없이 min~max 안에서도 필요량을 계산하고 반대 방향(수거) 해제를 표시한다")
    void aiDeployAppliesWithoutThreeBikeThreshold() {
        var result = StockJudgmentPolicy.judge(
                new StockJudgmentInput(6, 15, SEQ, basis(4, 8, 12, true), target("DEPLOY", 8), 0, 0, NOW));

        assertThat(result.appliedRule()).isEqualTo(AppliedRule.AI_TARGET);
        assertThat(result.ruleReason()).isNull();
        assertThat(result.direction()).isEqualTo(Direction.DEPLOY);
        assertThat(result.urgent()).isFalse();
        assertThat(result.priority()).isEqualTo(3);
        assertThat(result.requiredQty()).isEqualTo(2);
        assertThat(result.additionalQty()).isEqualTo(2);
        assertThat(result.excessQty()).isZero();
        assertThat(result.cancelUnstartedDeploy()).isFalse();
        assertThat(result.cancelUnstartedCollect()).isTrue();
        assertThat(result.splitQuantities()).containsExactly(2);
    }

    @Test
    @DisplayName("F-FOP-09 흐름 3: 방향이 바뀌면 미착수 반대 방향 작업 해제를 표시하고 새 방향 추가 배정량을 계산한다")
    void directionChangeMarksOppositeCancellation() {
        // 기준 4/8/12, 재고 5대, 배치 목표 8대, 미완료 수거 5대 -> 배치 3대 추가 + 미착수 수거 해제
        var result = StockJudgmentPolicy.judge(
                new StockJudgmentInput(5, 15, SEQ, basis(4, 8, 12, true), target("DEPLOY", 8), 0, 5, NOW));

        assertThat(result.appliedRule()).isEqualTo(AppliedRule.AI_TARGET);
        assertThat(result.direction()).isEqualTo(Direction.DEPLOY);
        assertThat(result.requiredQty()).isEqualTo(3);
        assertThat(result.additionalQty()).isEqualTo(3);
        assertThat(result.cancelUnstartedDeploy()).isFalse();
        assertThat(result.cancelUnstartedCollect()).isTrue();
    }

    @Test
    @DisplayName("F-FOP-09 흐름 3: AI COLLECT 목표에서 현재 재고가 목표 이하이면 필요량 0으로 양방향 미착수 작업을 취소한다")
    void aiCollectCancelsWhenNeedIsZero() {
        var result = StockJudgmentPolicy.judge(
                new StockJudgmentInput(9, 15, SEQ, basis(4, 8, 12, true), target("COLLECT", 10), 0, 3, NOW));

        assertThat(result.appliedRule()).isEqualTo(AppliedRule.AI_TARGET);
        assertThat(result.direction()).isEqualTo(Direction.NONE);
        assertThat(result.requiredQty()).isZero();
        assertThat(result.cancelUnstartedDeploy()).isTrue();
        assertThat(result.cancelUnstartedCollect()).isTrue();
        assertThat(result.splitQuantities()).isEmpty();
    }

    @Test
    @DisplayName("F-FOP-09 흐름 3: 같은 방향 미완료 배정량 P와 비교해 추가 배정량(Q-P)과 초과 배정량(P-Q)을 계산한다")
    void computesAdditionalAndExcessQuantitiesAgainstPending() {
        // Q = 13, P = 5 -> additional = 8 -> [5, 3]
        var more = StockJudgmentPolicy.judge(
                new StockJudgmentInput(25, 15, SEQ, basis(4, 8, 12, true), target("COLLECT", 12), 0, 5, NOW));
        assertThat(more.requiredQty()).isEqualTo(13);
        assertThat(more.additionalQty()).isEqualTo(8);
        assertThat(more.excessQty()).isZero();
        assertThat(more.cancelUnstartedDeploy()).isTrue();
        assertThat(more.cancelUnstartedCollect()).isFalse();
        assertThat(more.splitQuantities()).containsExactly(5, 3);

        // Q = 5, P = 5 -> 유지 (additional = 0, excess = 0)
        var exact = StockJudgmentPolicy.judge(
                new StockJudgmentInput(17, 15, SEQ, basis(4, 8, 12, true), target("COLLECT", 12), 0, 5, NOW));
        assertThat(exact.requiredQty()).isEqualTo(5);
        assertThat(exact.additionalQty()).isZero();
        assertThat(exact.excessQty()).isZero();
        assertThat(exact.cancelUnstartedCollect()).isFalse();
        assertThat(exact.splitQuantities()).isEmpty();

        // Q = 3, P = 7 -> 미착수분 4대 축소 (additional = 0, excess = 4)
        var shrink = StockJudgmentPolicy.judge(
                new StockJudgmentInput(15, 15, SEQ, basis(4, 8, 12, true), target("COLLECT", 12), 0, 7, NOW));
        assertThat(shrink.requiredQty()).isEqualTo(3);
        assertThat(shrink.additionalQty()).isZero();
        assertThat(shrink.excessQty()).isEqualTo(4);
        assertThat(shrink.cancelUnstartedCollect()).isFalse();
    }

    @Test
    @DisplayName("F-FOP-09 흐름 3: AI 목표 적용 중 완전 고갈(0대)과 포화 긴급(400% 이상)은 목표값 0·NONE·반대 방향이어도 긴급 유지한다")
    void aiTargetPreservesUrgentDepletionAndSaturation() {
        // 일반 상태 NONE -> 양방향 취소
        var normal = StockJudgmentPolicy.judge(
                new StockJudgmentInput(8, 15, SEQ, basis(4, 8, 12, true), target("NONE", null), 0, 0, NOW));
        assertThat(normal.direction()).isEqualTo(Direction.NONE);
        assertThat(normal.urgent()).isFalse();
        assertThat(normal.cancelUnstartedDeploy()).isTrue();
        assertThat(normal.cancelUnstartedCollect()).isTrue();

        // 0대 완전 고갈 + DEPLOY(targetStock=6) -> 긴급 DEPLOY, Q = 6
        var depletedDeploy = StockJudgmentPolicy.judge(
                new StockJudgmentInput(0, 15, SEQ, basis(4, 8, 12, true), target("DEPLOY", 6), 0, 0, NOW));
        assertThat(depletedDeploy.appliedRule()).isEqualTo(AppliedRule.AI_TARGET);
        assertThat(depletedDeploy.direction()).isEqualTo(Direction.DEPLOY);
        assertThat(depletedDeploy.urgent()).isTrue();
        assertThat(depletedDeploy.priority()).isEqualTo(1);
        assertThat(depletedDeploy.requiredQty()).isEqualTo(6);

        // 0대 완전 고갈 + DEPLOY(targetStock=0, min=0) -> 필요량 0이어도 적정 수량(4) 기준 긴급 DEPLOY 유지
        var depletedZeroTarget = StockJudgmentPolicy.judge(
                new StockJudgmentInput(0, 15, SEQ, basis(0, 4, 8, true), target("DEPLOY", 0), 0, 0, NOW));
        assertThat(depletedZeroTarget.direction()).isEqualTo(Direction.DEPLOY);
        assertThat(depletedZeroTarget.urgent()).isTrue();
        assertThat(depletedZeroTarget.priority()).isEqualTo(1);
        assertThat(depletedZeroTarget.requiredQty()).isEqualTo(4);
        assertThat(depletedZeroTarget.cancelUnstartedDeploy()).isFalse();
        assertThat(depletedZeroTarget.cancelUnstartedCollect()).isTrue();

        // 0대 완전 고갈 + 반대 방향 COLLECT(targetStock=8) -> 적정 수량(8) 기준 긴급 DEPLOY
        var depletedOppositeTarget = StockJudgmentPolicy.judge(
                new StockJudgmentInput(0, 15, SEQ, basis(4, 8, 12, true), target("COLLECT", 8), 0, 0, NOW));
        assertThat(depletedOppositeTarget.direction()).isEqualTo(Direction.DEPLOY);
        assertThat(depletedOppositeTarget.urgent()).isTrue();
        assertThat(depletedOppositeTarget.priority()).isEqualTo(1);
        assertThat(depletedOppositeTarget.requiredQty()).isEqualTo(8);
        assertThat(depletedOppositeTarget.cancelUnstartedCollect()).isTrue();

        // 0대 완전 고갈 + NONE -> 긴급 DEPLOY, Q = targetQty(8)
        var depletedNone = StockJudgmentPolicy.judge(
                new StockJudgmentInput(0, 15, SEQ, basis(4, 8, 12, true), target("NONE", null), 0, 0, NOW));
        assertThat(depletedNone.direction()).isEqualTo(Direction.DEPLOY);
        assertThat(depletedNone.urgent()).isTrue();
        assertThat(depletedNone.priority()).isEqualTo(1);
        assertThat(depletedNone.requiredQty()).isEqualTo(8);
        assertThat(depletedNone.splitQuantities()).containsExactly(5, 3);

        // 거치대 10개, 재고 40대(400%) + COLLECT(targetStock=9) -> 긴급 COLLECT, Q = 31
        var saturatedCollect = StockJudgmentPolicy.judge(
                new StockJudgmentInput(40, 10, SEQ, basis(3, 6, 9, true), target("COLLECT", 9), 0, 0, NOW));
        assertThat(saturatedCollect.direction()).isEqualTo(Direction.COLLECT);
        assertThat(saturatedCollect.urgent()).isTrue();
        assertThat(saturatedCollect.priority()).isEqualTo(1);
        assertThat(saturatedCollect.requiredQty()).isEqualTo(31);

        // 거치대 15개, 재고 60대(400%) + 반대 방향 DEPLOY(targetStock=8) -> 적정 수량(8) 기준 긴급 COLLECT 52대
        var saturatedOppositeTarget = StockJudgmentPolicy.judge(
                new StockJudgmentInput(60, 15, SEQ, basis(4, 8, 12, true), target("DEPLOY", 8), 0, 0, NOW));
        assertThat(saturatedOppositeTarget.direction()).isEqualTo(Direction.COLLECT);
        assertThat(saturatedOppositeTarget.urgent()).isTrue();
        assertThat(saturatedOppositeTarget.priority()).isEqualTo(1);
        assertThat(saturatedOppositeTarget.requiredQty()).isEqualTo(52);
        assertThat(saturatedOppositeTarget.cancelUnstartedDeploy()).isTrue();

        // 거치대 10개, 재고 40대(400%) + NONE -> 긴급 COLLECT, Q = 40 - 6 = 34
        var saturatedNone = StockJudgmentPolicy.judge(
                new StockJudgmentInput(40, 10, SEQ, basis(3, 6, 9, true), target("NONE", null), 0, 0, NOW));
        assertThat(saturatedNone.direction()).isEqualTo(Direction.COLLECT);
        assertThat(saturatedNone.urgent()).isTrue();
        assertThat(saturatedNone.priority()).isEqualTo(1);
        assertThat(saturatedNone.requiredQty()).isEqualTo(34);
    }

    @Test
    @DisplayName("F-FOP-09 흐름 3, D-FOP-03: 포화 긴급 경계는 거치대 수 400% 이상이며 399%(39/10)는 일반 수거이다")
    void saturationUrgencyBoundaryIs400Percent() {
        var below400 =
                StockJudgmentPolicy.judge(new StockJudgmentInput(39, 10, SEQ, basis(3, 6, 9, true), null, 0, 0, NOW));
        assertThat(below400.appliedRule()).isEqualTo(AppliedRule.LEGACY_RULE);
        assertThat(below400.direction()).isEqualTo(Direction.COLLECT);
        assertThat(below400.urgent()).isFalse();
        assertThat(below400.priority()).isEqualTo(3);
        assertThat(below400.requiredQty()).isEqualTo(33);

        var at400 =
                StockJudgmentPolicy.judge(new StockJudgmentInput(40, 10, SEQ, basis(3, 6, 9, true), null, 0, 0, NOW));
        assertThat(at400.appliedRule()).isEqualTo(AppliedRule.LEGACY_RULE);
        assertThat(at400.direction()).isEqualTo(Direction.COLLECT);
        assertThat(at400.urgent()).isTrue();
        assertThat(at400.priority()).isEqualTo(1);
        assertThat(at400.requiredQty()).isEqualTo(34);
    }

    @Test
    @DisplayName("F-FOP-09 흐름 3: 기존 규칙 경계값(min-3, max+3, 완충 구간 반대 방향 해제·기존 작업 최신화, min~max 취소, 0대 예외)을 판정한다")
    void legacyRuleBoundaries() {
        StockBasis b = basis(5, 8, 12, true);

        // min - 3 (= 2) -> DEPLOY 후보, Q = 8 - 2 = 6, 수거 해제
        var atMinMinus3 = StockJudgmentPolicy.judge(new StockJudgmentInput(2, 15, SEQ, b, null, 0, 0, NOW));
        assertThat(atMinMinus3.direction()).isEqualTo(Direction.DEPLOY);
        assertThat(atMinMinus3.requiredQty()).isEqualTo(6);
        assertThat(atMinMinus3.cancelUnstartedDeploy()).isFalse();
        assertThat(atMinMinus3.cancelUnstartedCollect()).isTrue();

        // 완충 구간(min - 1 = 4), 미완료 수거 3대 존재 -> 배치는 생성/취소 안 하되 반대 방향 수거는 반드시 해제
        var bufferLowOpposite = StockJudgmentPolicy.judge(new StockJudgmentInput(4, 15, SEQ, b, null, 0, 3, NOW));
        assertThat(bufferLowOpposite.direction()).isEqualTo(Direction.NONE);
        assertThat(bufferLowOpposite.cancelUnstartedDeploy()).isFalse();
        assertThat(bufferLowOpposite.cancelUnstartedCollect()).isTrue();

        // 완충 구간(max + 1 = 13), 미완료 배치 3대 존재 -> 수거는 생성/취소 안 하되 반대 방향 배치는 반드시 해제
        var bufferHighOpposite = StockJudgmentPolicy.judge(new StockJudgmentInput(13, 15, SEQ, b, null, 3, 0, NOW));
        assertThat(bufferHighOpposite.direction()).isEqualTo(Direction.NONE);
        assertThat(bufferHighOpposite.cancelUnstartedDeploy()).isTrue();
        assertThat(bufferHighOpposite.cancelUnstartedCollect()).isFalse();

        // min - 2 (= 3), 기존 배치 6대 있음 -> 신규 추가(0) 없이 최신 권장 수량(5)과 축소량(1) 계산 + 반대 방향 수거 해제
        var bufferLowPending = StockJudgmentPolicy.judge(new StockJudgmentInput(3, 15, SEQ, b, null, 6, 0, NOW));
        assertThat(bufferLowPending.direction()).isEqualTo(Direction.DEPLOY);
        assertThat(bufferLowPending.requiredQty()).isEqualTo(5);
        assertThat(bufferLowPending.additionalQty()).isZero();
        assertThat(bufferLowPending.excessQty()).isEqualTo(1);
        assertThat(bufferLowPending.cancelUnstartedDeploy()).isFalse();
        assertThat(bufferLowPending.cancelUnstartedCollect()).isTrue();

        // max + 2 (= 14), 기존 수거 8대 있음 -> 신규 추가(0) 없이 최신 권장 수량(6)과 축소량(2) 계산 + 반대 방향 배치 해제
        var bufferHighPending = StockJudgmentPolicy.judge(new StockJudgmentInput(14, 15, SEQ, b, null, 0, 8, NOW));
        assertThat(bufferHighPending.direction()).isEqualTo(Direction.COLLECT);
        assertThat(bufferHighPending.requiredQty()).isEqualTo(6);
        assertThat(bufferHighPending.additionalQty()).isZero();
        assertThat(bufferHighPending.excessQty()).isEqualTo(2);
        assertThat(bufferHighPending.cancelUnstartedDeploy()).isTrue();
        assertThat(bufferHighPending.cancelUnstartedCollect()).isFalse();

        // min~max 안 (= 5, 12) -> 양방향 미착수 작업 취소
        var atMin = StockJudgmentPolicy.judge(new StockJudgmentInput(5, 15, SEQ, b, null, 0, 0, NOW));
        assertThat(atMin.direction()).isEqualTo(Direction.NONE);
        assertThat(atMin.cancelUnstartedDeploy()).isTrue();
        assertThat(atMin.cancelUnstartedCollect()).isTrue();

        var atMax = StockJudgmentPolicy.judge(new StockJudgmentInput(12, 15, SEQ, b, null, 0, 0, NOW));
        assertThat(atMax.direction()).isEqualTo(Direction.NONE);
        assertThat(atMax.cancelUnstartedDeploy()).isTrue();
        assertThat(atMax.cancelUnstartedCollect()).isTrue();

        // max + 3 (= 15) -> COLLECT 후보, Q = 15 - 8 = 7, 배치 해제
        var atMaxPlus3 = StockJudgmentPolicy.judge(new StockJudgmentInput(15, 15, SEQ, b, null, 0, 0, NOW));
        assertThat(atMaxPlus3.direction()).isEqualTo(Direction.COLLECT);
        assertThat(atMaxPlus3.requiredQty()).isEqualTo(7);
        assertThat(atMaxPlus3.cancelUnstartedDeploy()).isTrue();
        assertThat(atMaxPlus3.cancelUnstartedCollect()).isFalse();
        assertThat(atMaxPlus3.splitQuantities()).containsExactly(5, 2);

        // min = 2, target = 2인데 현재 0대 -> 3대 미만(min-2)이어도 완전 고갈 예외로 긴급 DEPLOY
        var zeroException =
                StockJudgmentPolicy.judge(new StockJudgmentInput(0, 15, SEQ, basis(2, 2, 10, true), null, 0, 0, NOW));
        assertThat(zeroException.direction()).isEqualTo(Direction.DEPLOY);
        assertThat(zeroException.urgent()).isTrue();
        assertThat(zeroException.priority()).isEqualTo(1);
        assertThat(zeroException.requiredQty()).isEqualTo(2);
    }

    @Test
    @DisplayName("F-FOP-09 E4, E5, E7: 목표 누락·구순번·만료·범위이탈·정책미적용은 LEGACY_RULE, 기준 누락·만료는 HOLD로 판정한다")
    void ruleSelectionAndExpiryBoundaries() {
        // 기준 누락 -> HOLD / BASIS_MISSING (기존 미착수 작업 유지)
        var noBasis = StockJudgmentPolicy.judge(new StockJudgmentInput(0, 15, SEQ, null, null, 0, 0, NOW));
        assertThat(noBasis.appliedRule()).isEqualTo(AppliedRule.HOLD);
        assertThat(noBasis.ruleReason()).isEqualTo(RuleReason.BASIS_MISSING);
        assertThat(noBasis.cancelUnstartedDeploy()).isFalse();
        assertThat(noBasis.cancelUnstartedCollect()).isFalse();

        // 기준 시작 전(now < windowStart) 및 만료 경계(now == windowEnd) -> HOLD / BASIS_EXPIRED
        var beforeBasis = StockJudgmentPolicy.judge(new StockJudgmentInput(
                0, 15, SEQ, basis(4, 8, 12, true), target("DEPLOY", 8), 0, 0, WIN_START.minusSeconds(1)));
        assertThat(beforeBasis.appliedRule()).isEqualTo(AppliedRule.HOLD);
        assertThat(beforeBasis.ruleReason()).isEqualTo(RuleReason.BASIS_EXPIRED);

        var expiredBasis = StockJudgmentPolicy.judge(
                new StockJudgmentInput(0, 15, SEQ, basis(4, 8, 12, true), target("DEPLOY", 8), 0, 0, WIN_END));
        assertThat(expiredBasis.appliedRule()).isEqualTo(AppliedRule.HOLD);
        assertThat(expiredBasis.ruleReason()).isEqualTo(RuleReason.BASIS_EXPIRED);

        // 정책 미적용(E7) -> LEGACY_RULE / POLICY_UNAPPLIED
        var forecastOnly = StockJudgmentPolicy.judge(
                new StockJudgmentInput(1, 15, SEQ, basis(4, 8, 12, false), target("DEPLOY", 8), 0, 0, NOW));
        assertThat(forecastOnly.appliedRule()).isEqualTo(AppliedRule.LEGACY_RULE);
        assertThat(forecastOnly.ruleReason()).isEqualTo(RuleReason.POLICY_UNAPPLIED);

        // 목표 누락(null, 다른 planId, 구 policySeq) -> LEGACY_RULE / TARGET_MISSING
        var missingTarget =
                StockJudgmentPolicy.judge(new StockJudgmentInput(1, 15, SEQ, basis(4, 8, 12, true), null, 0, 0, NOW));
        assertThat(missingTarget.ruleReason()).isEqualTo(RuleReason.TARGET_MISSING);

        var mismatchPlan = StockJudgmentPolicy.judge(new StockJudgmentInput(
                1,
                15,
                SEQ,
                basis(4, 8, 12, true),
                new TruckTargetSnapshot("plan-other", SEQ, "DEPLOY", 8, TGT_START, TGT_END),
                0,
                0,
                NOW));
        assertThat(mismatchPlan.ruleReason()).isEqualTo(RuleReason.TARGET_MISSING);

        var staleSeq = StockJudgmentPolicy.judge(new StockJudgmentInput(
                1,
                15,
                SEQ,
                basis(4, 8, 12, true),
                new TruckTargetSnapshot("plan-1", SEQ - 1, "DEPLOY", 8, TGT_START, TGT_END),
                0,
                0,
                NOW));
        assertThat(staleSeq.appliedRule()).isEqualTo(AppliedRule.LEGACY_RULE);
        assertThat(staleSeq.ruleReason()).isEqualTo(RuleReason.TARGET_MISSING);

        // 목표 시작 전(now < validFrom) 및 만료 경계(now == validUntil) -> LEGACY_RULE / TARGET_EXPIRED
        var beforeTarget = StockJudgmentPolicy.judge(new StockJudgmentInput(
                1,
                15,
                SEQ,
                new StockBasis("plan-1", 4, 8, 12, true, WIN_START.minusMinutes(10), WIN_END),
                target("DEPLOY", 8),
                0,
                0,
                TGT_START.minusSeconds(1)));
        assertThat(beforeTarget.ruleReason()).isEqualTo(RuleReason.TARGET_EXPIRED);

        var expiredTarget = StockJudgmentPolicy.judge(
                new StockJudgmentInput(1, 15, SEQ, basis(4, 8, 12, true), target("DEPLOY", 8), 0, 0, TGT_END));
        assertThat(expiredTarget.ruleReason()).isEqualTo(RuleReason.TARGET_EXPIRED);

        // 형식·범위 무효 목표 -> LEGACY_RULE / TARGET_INVALID
        assertThat(StockJudgmentPolicy.judge(
                                new StockJudgmentInput(1, 15, SEQ, basis(4, 8, 12, true), target("NONE", 5), 0, 0, NOW))
                        .ruleReason())
                .isEqualTo(RuleReason.TARGET_INVALID);
        assertThat(StockJudgmentPolicy.judge(new StockJudgmentInput(
                                1, 15, SEQ, basis(4, 8, 12, true), target("DEPLOY", 10), 0, 0, NOW))
                        .ruleReason())
                .isEqualTo(RuleReason.TARGET_INVALID);
        assertThat(StockJudgmentPolicy.judge(new StockJudgmentInput(
                                1, 15, SEQ, basis(4, 8, 12, true), target("COLLECT", 6), 0, 0, NOW))
                        .ruleReason())
                .isEqualTo(RuleReason.TARGET_INVALID);
        assertThat(StockJudgmentPolicy.judge(new StockJudgmentInput(
                                1, 15, SEQ, basis(4, 8, 12, true), target("UNKNOWN", 6), 0, 0, NOW))
                        .ruleReason())
                .isEqualTo(RuleReason.TARGET_INVALID);
    }

    @Test
    @DisplayName("F-FOP-09 D-FOP-03: 5대 단위 수량 분할 규칙을 경계값마다 검증한다")
    void splitsQuantitiesInUnitsOfFive() {
        assertThat(StockJudgmentPolicy.split(0)).isEmpty();
        assertThat(StockJudgmentPolicy.split(3)).isEqualTo(List.of(3));
        assertThat(StockJudgmentPolicy.split(5)).isEqualTo(List.of(5));
        assertThat(StockJudgmentPolicy.split(13)).isEqualTo(List.of(5, 5, 3));
        assertThat(StockJudgmentPolicy.split(22)).isEqualTo(List.of(5, 5, 5, 5, 2));
    }
}
