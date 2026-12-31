package com.moduta.prediction.domain.refresh;

import com.moduta.prediction.domain.ops.OpsCenter;
import com.moduta.prediction.domain.relocation.CurrentPlan;
import org.jspecify.annotations.Nullable;

/**
 * 트럭 요청에 넣는 센터 하나.
 *
 * @param ops 유효한 운행 현황. 대여소는 요청에 넣은 그 센터의 것만 남긴다. '현황 없음'이면 null
 * @param currentPlan 전체 목표를 요청할 때 넣는 지금 계획. 유효한 계획이 없거나 그 계획의 대여소가 요청에 없으면 null
 */
public record CenterInput(
        String centerId, @Nullable OpsCenter ops, @Nullable CurrentPlan currentPlan) {}
