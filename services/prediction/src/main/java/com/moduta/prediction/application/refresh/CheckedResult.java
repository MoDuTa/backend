package com.moduta.prediction.application.refresh;

import com.moduta.prediction.domain.refresh.CallCounts;
import com.moduta.prediction.domain.refresh.Omission;
import com.moduta.prediction.domain.refresh.PolicyPeriod;
import com.moduta.prediction.domain.refresh.StationHold;
import java.util.List;

/** 값을 확인한 응답 하나. 저장은 호출을 끝내는 트랜잭션에서 한다. */
interface CheckedResult {

    /** 저장할 것이 하나도 없는지. 참이면 예측 기준 시각을 기다리지 않는다. */
    boolean isEmpty();

    long policySeq();

    List<StationHold> holds();

    List<Omission> omissions();

    /** 결과를 저장하고 이벤트를 남긴다. 저장한 수를 돌려준다. */
    CallCounts save(PolicyPeriod period);
}
