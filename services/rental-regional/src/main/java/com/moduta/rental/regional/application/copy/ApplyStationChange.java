package com.moduta.rental.regional.application.copy;

import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.copy.StationSnapshot;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-26 사본 갱신·대조(1·2단계, 대여소). 같은 버전의 좌표와 비콘 목록을 한 트랜잭션에서 함께 바꾼다. */
@Service
@RequiredArgsConstructor
public class ApplyStationChange {

    private final StationCopyRepository stations;

    /**
     * 반영한 결과
     *
     * @param isApplied 반영했는지
     * @param movedBeaconIds 다른 대여소에서 옮긴 비콘. 이벤트로 옮겼으면 {@link ConfirmMovedBeacons}로 원본에 확인한다
     */
    public record Result(boolean isApplied, List<String> movedBeaconIds) {}

    /**
     * 사본보다 큰 버전일 때만 반영한다.
     *
     * @param isJustAsked 원본에 방금 물은 한 곳의 값인지. 그러면 같은 버전이어도 비콘 목록을 다시 맞춘다(D-RNT-180)
     */
    @Transactional
    public Result execute(StationSnapshot station, boolean isJustAsked) {
        int saved = isJustAsked ? stations.upsertIfNotOlder(station) : stations.upsertIfNewer(station);
        if (saved == 0) {
            return new Result(false, List.of());
        }
        return new Result(true, stations.replaceBeacons(station));
    }
}
