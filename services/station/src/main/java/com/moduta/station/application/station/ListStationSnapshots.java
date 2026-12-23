package com.moduta.station.application.station;

import static com.moduta.station.domain.StationErrorCode.STN_INVALID_INPUT;
import static com.moduta.station.domain.StationErrorCode.STN_SNAPSHOT_LIMIT;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.station.dto.ListStationSnapshotsCommand;
import com.moduta.station.application.station.dto.StationSnapshotResult;
import com.moduta.station.application.station.mapper.StationSnapshotResultMapper;
import com.moduta.station.domain.station.StationIds;
import com.moduta.station.domain.station.StationSnapshotRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-STN-11 사본 대조용 조회. API-STN-16 요청 건수는 중복과 다른 지역 번호를 빼기 전에 확인한다. */
@Service
@RequiredArgsConstructor
public class ListStationSnapshots {
    public static final int LIMIT = 500;
    private final StationSnapshotRepository repository;
    private final StationSnapshotResultMapper mapper;
    private final DeploymentNames deployment;

    public List<StationSnapshotResult> execute(ListStationSnapshotsCommand command) {
        var ids = command.getStationIds();
        if (ids == null || ids.isEmpty()) throw new BusinessException(STN_INVALID_INPUT);
        if (ids.size() > LIMIT) throw new BusinessException(STN_SNAPSHOT_LIMIT);
        for (String id : ids) {
            if (id.length() != 40 || id.startsWith("000") || !StationIds.isLocal(id, id.substring(0, 3))) {
                throw new BusinessException(STN_INVALID_INPUT);
            }
        }
        String prefix = deployment.tenantId().orElseThrow().value() + "-";
        List<String> local =
                ids.stream().filter(id -> id.startsWith(prefix)).distinct().toList();
        return mapper.toSnapshots(repository.byStations(local));
    }
}
