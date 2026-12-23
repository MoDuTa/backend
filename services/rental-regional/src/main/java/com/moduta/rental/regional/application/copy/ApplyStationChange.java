package com.moduta.rental.regional.application.copy;

import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.copy.StationSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-26 사본 갱신·대조(1·2단계, 대여소). 같은 버전의 좌표와 비콘 목록을 한 트랜잭션에서 함께 바꾼다. */
@Service
@RequiredArgsConstructor
public class ApplyStationChange {

    private final StationCopyRepository stations;

    /**
     * 사본보다 큰 버전일 때만 반영한다.
     *
     * @param isJustAsked 막힌 판정 때문에 원본에 방금 물은 값인지. 그러면 같은 버전이어도 비콘 목록을 다시 맞춘다(D-RNT-180)
     * @return 반영했는지
     */
    @Transactional
    public boolean execute(StationSnapshot station, boolean isJustAsked) {
        int saved = isJustAsked ? stations.upsertIfNotOlder(station) : stations.upsertIfNewer(station);
        if (saved == 0) {
            return false;
        }
        stations.replaceBeacons(station);
        return true;
    }
}
