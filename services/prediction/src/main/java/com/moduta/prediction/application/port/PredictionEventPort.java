package com.moduta.prediction.application.port;

import com.moduta.prediction.domain.mileage.MileagePolicy;
import com.moduta.prediction.domain.refresh.PolicyPeriod;
import com.moduta.prediction.domain.relocation.CenterTargets;
import com.moduta.prediction.domain.relocation.RelocationPlan;
import java.util.List;

/** 예측 결과를 알리는 이벤트(EV-PRD-01·02·03). 결과를 저장하는 트랜잭션 안에서 부른다. */
public interface PredictionEventPort {

    /**
     * EV-PRD-01 마일리지 정책.
     *
     * @param targetStationIds 예측 대상 대여소 전부. {@code policies}에 없는 대여소는 보류로 담는다
     */
    void publishMileagePolicy(PolicyPeriod period, List<String> targetStationIds, List<MileagePolicy> policies);

    /** EV-PRD-02 재배치 전체 계획. 초기 트럭 목표는 {@code period}의 끝까지 쓴다. */
    void publishRelocationPlan(PolicyPeriod period, RelocationPlan plan);

    /** EV-PRD-03 재배치 전체 목표. */
    void publishTruckTargets(PolicyPeriod period, CenterTargets targets);
}
