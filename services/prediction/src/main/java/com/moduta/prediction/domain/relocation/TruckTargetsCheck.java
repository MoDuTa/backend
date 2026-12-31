package com.moduta.prediction.domain.relocation;

import com.moduta.prediction.domain.refresh.AnswerRows;
import com.moduta.prediction.domain.refresh.CheckedAnswer;
import com.moduta.prediction.domain.refresh.Omission;
import com.moduta.prediction.domain.refresh.OmissionReason;
import com.moduta.prediction.domain.refresh.StationAnswer;
import com.moduta.prediction.domain.refresh.StationAnswer.TruckValue;
import com.moduta.prediction.domain.refresh.StationHold;
import com.moduta.prediction.domain.refresh.StationInput;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/** 전체 목표 응답을 확인해 센터별로 묶는다(F-PRD-05 5단계). 센터는 응답이 아니라 요청에 담은 값을 쓴다. */
public final class TruckTargetsCheck {

    private TruckTargetsCheck() {}

    /**
     * 센터마다 목표를 묶는다.
     *
     * @param plans 요청에 담은 센터별 지금 계획. 계획은 전체 계획 회차만 바꾸므로 저장할 때도 같다. 다른 계획의 목표가 하나라도 오면 그 센터의 목표를 모두 버린다(E6)
     */
    public static CheckedAnswer<CenterTargets> check(AnswerRows<TruckValue> answer, Map<String, CurrentPlan> plans) {
        List<StationHold> holds = new ArrayList<>();
        List<Omission> omissions = new ArrayList<>(answer.omissions());
        Map<String, Map<StationInput, StationAnswer<TruckValue>>> centers = new TreeMap<>();
        answer.rows().forEach((station, row) -> {
            if (row.isAvailable()) {
                centers.computeIfAbsent(station.centerId(), key -> new LinkedHashMap<>())
                        .put(station, row);
            } else {
                holds.add(StationHold.of(station.stationId(), row.reason()));
            }
        });

        List<CenterTargets> results = new ArrayList<>();
        centers.forEach((centerId, rows) -> {
            CurrentPlan plan = plans.get(centerId);
            if (plan == null || rows.values().stream().anyMatch(row -> isOtherPlan(plan, row.value()))) {
                omissions.add(Omission.ofCenter(OmissionReason.PLAN_MISMATCH, centerId));
                return;
            }
            Set<String> plannedIds = plan.stationIds();
            List<TruckGoal> goals = new ArrayList<>();
            rows.forEach((station, row) -> TruckGoalCheck.check(row)
                    .filter(goal -> row.value() != null && row.value().planId() != null)
                    .filter(goal -> plannedIds.contains(goal.stationId()))
                    .ifPresentOrElse(
                            goals::add,
                            () -> omissions.add(
                                    Omission.ofStation(OmissionReason.BAD_TARGET, centerId, station.stationId()))));
            if (!goals.isEmpty()) {
                results.add(new CenterTargets(centerId, plan.planId(), goals));
            }
        });
        return new CheckedAnswer<>(results, holds, omissions);
    }

    /** 계획 번호가 빠진 것은 그 대여소의 값이 잘못된 것이라 센터를 버리지 않는다. */
    private static boolean isOtherPlan(CurrentPlan plan, @Nullable TruckValue value) {
        return value != null && value.planId() != null && !plan.planId().equals(value.planId());
    }
}
