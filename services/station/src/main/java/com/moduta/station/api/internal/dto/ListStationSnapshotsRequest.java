package com.moduta.station.api.internal.dto;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** F-STN-11 사본 대조용 조회. API-STN-16 대조할 대여소 번호들. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ListStationSnapshotsRequest {
    @JsonSetter(nulls = Nulls.FAIL, contentNulls = Nulls.FAIL)
    private @Nullable List<String> stationIds;
}
