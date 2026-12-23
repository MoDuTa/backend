package com.moduta.station.api.internal.mapper;

import com.moduta.station.api.internal.dto.ListStationSnapshotsRequest;
import com.moduta.station.api.internal.dto.StationSnapshotResponse;
import com.moduta.station.api.internal.dto.StationVersionResponse;
import com.moduta.station.application.station.dto.ListStationSnapshotsCommand;
import com.moduta.station.application.station.dto.StationSnapshotResult;
import com.moduta.station.application.station.dto.StationVersionResult;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** F-STN-11 사본 대조용 조회. API-STN-15~17의 내부 서비스용 요청과 응답. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface InternalStationSnapshotApiMapper {
    ListStationSnapshotsCommand toCommand(ListStationSnapshotsRequest request);

    StationVersionResponse toResponse(StationVersionResult result);

    StationSnapshotResponse toResponse(StationSnapshotResult result);

    List<StationVersionResponse> toVersions(List<StationVersionResult> results);

    List<StationSnapshotResponse> toSnapshots(List<StationSnapshotResult> results);
}
