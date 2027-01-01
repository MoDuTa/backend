package com.moduta.prediction.application.query.dto;

import com.moduta.prediction.domain.refresh.RefreshStatus;
import com.moduta.prediction.domain.relocation.CenterPlan;
import com.moduta.prediction.domain.relocation.PlannedStation;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 센터의 계획 최신 상태
 *
 * @param refreshStatus 트럭 API의 예측 상태. 첫 성공 전이면 null
 * @param plan 지금 유효한 계획. 없으면 null
 * @param stations 계획에 든 대여소 전부를 번호순으로. 계획이 없으면 비어 있다
 */
public record GetCenterPlanStateResult(
        String centerId,
        @Nullable RefreshStatus refreshStatus,
        @Nullable CenterPlan plan,
        List<PlannedStation> stations) {}
