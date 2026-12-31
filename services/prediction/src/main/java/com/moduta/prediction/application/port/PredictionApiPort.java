package com.moduta.prediction.application.port;

import com.moduta.prediction.domain.refresh.StationAnswer.ForecastValue;
import com.moduta.prediction.domain.refresh.StationAnswer.MileageValue;
import com.moduta.prediction.domain.refresh.StationAnswer.TruckValue;
import java.util.Optional;

/** AI팀의 예측 API(API 명세서 3.3). 오류를 던지지 않고 실패 사유로 돌려준다. */
public interface PredictionApiPort {

    /** 준비 상태 조회에서 받은 묶음 버전. 받지 못했으면 비어 있다(D-PRD-40). */
    Optional<String> findBundleVersion();

    ApiReply<ForecastValue> forecast(PredictionRequest request);

    ApiReply<MileageValue> mileage(PredictionRequest request);

    ApiReply<TruckValue> truck(PredictionRequest request);
}
