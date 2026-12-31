package com.moduta.prediction.domain.relocation;

import com.moduta.prediction.domain.refresh.AnswerRows;
import com.moduta.prediction.domain.refresh.CheckedAnswer;
import com.moduta.prediction.domain.refresh.Omission;
import com.moduta.prediction.domain.refresh.OmissionReason;
import com.moduta.prediction.domain.refresh.StationAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.PlanAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.TruckValue;
import com.moduta.prediction.domain.refresh.StationHold;
import com.moduta.prediction.domain.refresh.StationInput;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** 전체 계획 응답을 확인해 센터별 계획으로 묶는다(F-PRD-05 5단계). 센터는 응답이 아니라 요청에 담은 값을 쓴다. */
public final class FullPlanCheck {

    private final AnswerRows<TruckValue> answer;
    private final OffsetDateTime from;
    private final OffsetDateTime until;
    private final List<RelocationPlan> plans = new ArrayList<>();
    private final List<StationHold> holds = new ArrayList<>();
    private final List<Omission> omissions;

    private FullPlanCheck(AnswerRows<TruckValue> answer, OffsetDateTime from, OffsetDateTime until) {
        this.answer = answer;
        this.from = from;
        this.until = until;
        this.omissions = new ArrayList<>(answer.omissions());
    }

    /**
     * 센터마다 계획 하나로 묶는다.
     *
     * @param stations 요청에 넣은 대여소
     * @param from 이 회차의 예측 기준 시각
     * @param until 다음 2시간 경계. AI 서버는 계획의 적용 구간이 이 둘과 다르면 다음 요청에서 무효로 본다
     */
    public static CheckedAnswer<RelocationPlan> check(
            List<StationInput> stations, AnswerRows<TruckValue> answer, OffsetDateTime from, OffsetDateTime until) {
        FullPlanCheck check = new FullPlanCheck(answer, from, until);
        Map<String, List<StationInput>> centers = new TreeMap<>();
        stations.forEach(station -> centers.computeIfAbsent(station.centerId(), key -> new ArrayList<>())
                .add(station));
        centers.forEach(check::checkCenter);
        return new CheckedAnswer<>(check.plans, check.holds, check.omissions);
    }

    private void checkCenter(String centerId, List<StationInput> stations) {
        Map<StationInput, PlanAnswer> answers = new LinkedHashMap<>();
        for (StationInput station : stations) {
            StationAnswer<TruckValue> row = answer.rows().get(station);
            if (row == null) {
                continue;
            }
            if (!row.isAvailable()) {
                holds.add(StationHold.of(station.stationId(), row.reason()));
            }
            if (row.plan() != null) {
                answers.put(station, row.plan());
            }
        }
        if (answers.isEmpty()) {
            omissions.add(Omission.ofCenter(OmissionReason.NO_STANDARD, centerId));
            return;
        }
        PlanAnswer first = answers.values().iterator().next();
        String planId = first.planId();
        OffsetDateTime validFrom = first.validFrom();
        OffsetDateTime validUntil = first.validUntil();
        if (planId == null
                || planId.isBlank()
                || validFrom == null
                || validUntil == null
                || !validFrom.isEqual(from)
                || !validUntil.isEqual(until)
                || !answers.values().stream().allMatch(plan -> isSamePlan(first, plan))) {
            omissions.add(Omission.ofCenter(OmissionReason.BAD_PLAN, centerId));
            return;
        }

        List<StockStandard> standards = new ArrayList<>();
        answers.forEach((station, plan) -> standard(station, plan)
                .ifPresentOrElse(standards::add, () -> omit(OmissionReason.BAD_STANDARD, station)));
        if (standards.isEmpty()) {
            omissions.add(Omission.ofCenter(OmissionReason.NO_STANDARD, centerId));
            return;
        }
        plans.add(new RelocationPlan(
                centerId, planId, validFrom, validUntil, standards, goals(planId, stations, answers, standards)));
    }

    /** 재고 기준을 버린 대여소의 목표는 이미 남긴 사유로 함께 버린다. 기준이 아예 오지 않은 대여소의 목표는 쓸 수 없는 목표로 남긴다. */
    private List<TruckGoal> goals(
            String planId,
            List<StationInput> stations,
            Map<StationInput, PlanAnswer> answers,
            List<StockStandard> standards) {
        Set<String> plannedIds =
                standards.stream().map(StockStandard::stationId).collect(Collectors.toSet());
        List<TruckGoal> goals = new ArrayList<>();
        for (StationInput station : stations) {
            StationAnswer<TruckValue> row = answer.rows().get(station);
            boolean hasStandard = plannedIds.contains(station.stationId());
            if (row == null || !row.isAvailable() || (answers.containsKey(station) && !hasStandard)) {
                continue;
            }
            TruckValue value = row.value();
            Optional<TruckGoal> goal = TruckGoalCheck.check(row)
                    .filter(found -> hasStandard)
                    .filter(found -> value != null && planId.equals(value.planId()));
            goal.ifPresentOrElse(goals::add, () -> omit(OmissionReason.BAD_TARGET, station));
        }
        return goals;
    }

    private void omit(OmissionReason reason, StationInput station) {
        omissions.add(Omission.ofStation(reason, station.centerId(), station.stationId()));
    }

    private static Optional<StockStandard> standard(StationInput station, PlanAnswer plan) {
        Integer min = plan.minStock();
        Integer optimal = plan.optimalStock();
        Integer max = plan.maxStock();
        if (min == null || optimal == null || max == null) {
            return Optional.empty();
        }
        return Optional.of(new StockStandard(station.stationId(), min, optimal, max))
                .filter(standard -> standard.isWithin(station.rackCount()));
    }

    private static boolean isSamePlan(PlanAnswer first, PlanAnswer other) {
        return Objects.equals(first.planId(), other.planId())
                && isSameTime(first.validFrom(), other.validFrom())
                && isSameTime(first.validUntil(), other.validUntil());
    }

    private static boolean isSameTime(@Nullable OffsetDateTime a, @Nullable OffsetDateTime b) {
        return a != null && b != null && a.isEqual(b);
    }
}
