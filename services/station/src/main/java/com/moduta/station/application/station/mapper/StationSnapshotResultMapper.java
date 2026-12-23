package com.moduta.station.application.station.mapper;

import com.moduta.station.application.station.dto.StationSnapshotResult;
import com.moduta.station.application.station.dto.StationVersionResult;
import com.moduta.station.domain.station.StationSnapshotRepository.Snapshot;
import com.moduta.station.domain.station.StationSnapshotRepository.Version;
import java.util.List;
import org.mapstruct.Mapper;
import org.mapstruct.NullValueMappingStrategy;

/** F-STN-11 사본 대조용 조회. 번호 목록과 상세 결과를 구분한다. */
@Mapper(nullValueMappingStrategy = NullValueMappingStrategy.RETURN_DEFAULT)
public interface StationSnapshotResultMapper {
    StationVersionResult toResult(Version version);

    StationSnapshotResult toResult(Snapshot snapshot);

    List<StationVersionResult> toVersions(List<Version> versions);

    List<StationSnapshotResult> toSnapshots(List<Snapshot> snapshots);
}
