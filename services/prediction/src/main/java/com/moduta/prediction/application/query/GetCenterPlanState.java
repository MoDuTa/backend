package com.moduta.prediction.application.query;

import com.moduta.prediction.application.query.dto.GetCenterPlanStateResult;
import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.PredictionApiStateRepository;
import com.moduta.prediction.domain.refresh.RefreshStatus;
import com.moduta.prediction.domain.relocation.CenterPlan;
import com.moduta.prediction.domain.relocation.CenterPlanStateRepository;
import com.moduta.prediction.domain.relocation.RelocationPlanRepository;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * F-PRD-06 계획 최신 상태 제공. 저장해 둔 것만 답하고 예측 API를 새로 부르지 않는다.
 *
 * <p>적용 구간이 지났으면 '계획 없음'이다. 포화도 표시에 이어 쓰는 직전 재고 기준(D-PRD-26)은 여기에 쓰지 않는다. 센터 사본이 없어 모르는 센터 번호도 '계획
 * 없음'으로 답한다(D-PRD-31).
 */
@Service
@RequiredArgsConstructor
public class GetCenterPlanState {

    private final SnapshotReader snapshot;
    private final CenterPlanStateRepository planStates;
    private final RelocationPlanRepository relocationPlans;
    private final PredictionApiStateRepository apiStates;

    public GetCenterPlanStateResult execute(String centerId) {
        return snapshot.read(now -> read(centerId, now));
    }

    private GetCenterPlanStateResult read(String centerId, OffsetDateTime now) {
        @Nullable
        RefreshStatus refreshStatus = apiStates.findStatus(ApiType.TRUCK).orElse(null);
        @Nullable
        CenterPlan plan = planStates
                .findPlan(centerId)
                .filter(found -> found.isValidAt(now))
                .orElse(null);
        return new GetCenterPlanStateResult(
                centerId, refreshStatus, plan, plan == null ? List.of() : relocationPlans.findStations(plan));
    }
}
