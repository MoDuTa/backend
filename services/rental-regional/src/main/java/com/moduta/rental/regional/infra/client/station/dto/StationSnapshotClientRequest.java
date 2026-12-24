package com.moduta.rental.regional.infra.client.station.dto;

import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;

/** API-STN-16 요청 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class StationSnapshotClientRequest {
    private final List<String> stationIds;
}
