package com.moduta.station.application.station;

import static com.moduta.station.domain.StationErrorCode.STN_INVALID_INPUT;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.station.application.station.dto.StationVersionResult;
import com.moduta.station.application.station.mapper.StationSnapshotResultMapper;
import com.moduta.station.domain.station.StationIds;
import com.moduta.station.domain.station.StationSnapshotRepository;
import com.moduta.station.domain.station.StationSnapshotRepository.Version;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** F-STN-11 사본 대조용 조회. API-STN-15 폐쇄 지점을 포함한 번호와 버전 목록. */
@Service
@RequiredArgsConstructor
public class ListStationVersions {
    private static final int PAGE_SIZE = 5000;
    private final StationSnapshotRepository repository;
    private final StationSnapshotResultMapper mapper;
    private final DeploymentNames deployment;
    private final CursorCodec cursors;

    public PageSlice<StationVersionResult, String> execute(@Nullable String cursor) {
        if ("".equals(cursor)) throw new BusinessException(STN_INVALID_INPUT);
        String region = deployment.tenantId().orElseThrow().value();
        Object[] conditions = {"API-STN-15", region, PAGE_SIZE};
        String after = cursors.decode(cursor, String.class, conditions);
        if (after != null && !StationIds.isLocal(after, region)) throw new BusinessException(STN_INVALID_INPUT);
        var page = PageSlice.of(repository.versions(after, PAGE_SIZE + 1), PAGE_SIZE, Version::stationId);
        return new PageSlice<>(mapper.toVersions(page.items()), cursors.encode(page.nextKey(), conditions), PAGE_SIZE);
    }
}
