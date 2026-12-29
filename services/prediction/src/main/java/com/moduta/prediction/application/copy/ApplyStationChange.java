package com.moduta.prediction.application.copy;

import com.moduta.prediction.domain.copy.StationCopyRepository;
import com.moduta.prediction.domain.copy.StationSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-PRD-04 예측 대상 사본 반영(1단계, 대여소). 이벤트와 하루 한 번 대조가 함께 쓴다. */
@Service
@RequiredArgsConstructor
public class ApplyStationChange {

    private final StationCopyRepository stations;

    /**
     * 사본보다 큰 버전일 때만 반영한다(E1).
     *
     * @return 사본을 바꿨는지
     */
    @Transactional
    public boolean execute(StationSnapshot station) {
        return stations.upsertIfNewer(station) == 1;
    }
}
