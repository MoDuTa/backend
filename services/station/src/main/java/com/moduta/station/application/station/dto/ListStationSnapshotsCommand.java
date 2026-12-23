package com.moduta.station.application.station.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** F-STN-11 사본 대조용 조회. API-STN-16 요청 상한 검사에 사용하는 원본 목록. */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class ListStationSnapshotsCommand {
    private final @Nullable List<String> stationIds;
}
