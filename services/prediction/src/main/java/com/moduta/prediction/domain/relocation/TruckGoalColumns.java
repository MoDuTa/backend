package com.moduta.prediction.domain.relocation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** 계획의 초기 목표와 전체 목표가 함께 쓰는 컬럼 값. 목표가 없는 대여소는 모두 null이다. */
record TruckGoalColumns(List<? extends @Nullable TruckGoal> goals) {

    static TruckGoalColumns of(List<? extends @Nullable TruckGoal> goals) {
        return new TruckGoalColumns(goals);
    }

    Map<String, Object> toParams() {
        Map<String, Object> params = new HashMap<>();
        params.put("directions", texts(goal -> goal.direction().name()));
        params.put("targetStocks", numbers(TruckGoal::truckTargetStock));
        params.put("policies", texts(TruckGoal::policy));
        params.put("policyVersions", texts(TruckGoal::policyVersion));
        params.put("policyReasons", texts(TruckGoal::policyReason));
        params.put("interventionPercents", numbers(TruckGoal::interventionPercent));
        return params;
    }

    private @Nullable String[] texts(Function<TruckGoal, @Nullable String> column) {
        return goals.stream()
                .map(goal -> goal == null ? null : column.apply(goal))
                .toArray(String[]::new);
    }

    private @Nullable Integer[] numbers(Function<TruckGoal, @Nullable Integer> column) {
        return goals.stream()
                .map(goal -> goal == null ? null : column.apply(goal))
                .toArray(Integer[]::new);
    }
}
