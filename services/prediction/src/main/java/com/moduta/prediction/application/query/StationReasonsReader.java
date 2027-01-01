package com.moduta.prediction.application.query;

import com.moduta.prediction.domain.refresh.ApiType;
import com.moduta.prediction.domain.refresh.RefreshHoldRepository;
import com.moduta.prediction.domain.refresh.RefreshOmissionRepository;
import com.moduta.prediction.domain.refresh.StationReasons;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 한 회차의 한 API에서 대여소의 결과가 없는 사유를 읽는다. */
@Component
@RequiredArgsConstructor
class StationReasonsReader {

    private final RefreshOmissionRepository omissions;
    private final RefreshHoldRepository holds;

    /** 끝난 호출이 아직 없어 {@code baseAt}이 null이면 사유도 없다. */
    StationReasons read(ApiType api, @Nullable OffsetDateTime baseAt, Collection<String> stationIds) {
        if (baseAt == null) {
            return new StationReasons(Map.of(), Map.of(), Map.of());
        }
        return new StationReasons(
                omissions.findCenterReasons(baseAt, api),
                omissions.findStationReasons(baseAt, api, stationIds),
                holds.findReasons(baseAt, api, stationIds));
    }
}
