package com.moduta.station.application.station;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.station.dto.GetAdminStationResult;
import com.moduta.station.application.station.mapper.AdminStationReadResultMapper;
import com.moduta.station.domain.StationErrorCode;
import com.moduta.station.domain.station.AdminStationReadRepository;
import com.moduta.station.domain.station.AdminStationReadRepository.Detail;
import com.moduta.station.domain.station.AdminStationReadRepository.Inventory;
import com.moduta.station.domain.station.StationIds;
import com.moduta.station.domain.station.StationInventoryView;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. API-STN-05 관리 대여소 상세. */
@Service
@RequiredArgsConstructor
public class GetAdminStation {
    private final AdminStationReadRepository repository;
    private final AdminStationReadResultMapper mapper;
    private final DeploymentNames deployment;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GetAdminStationResult execute(String stationId) {
        if (!StationIds.isLocal(stationId, deployment.tenantId().orElseThrow().value())) {
            throw new BusinessException(StationErrorCode.STN_STATION_NOT_FOUND);
        }
        Detail station = repository
                .find(stationId)
                .orElseThrow(() -> new BusinessException(StationErrorCode.STN_STATION_NOT_FOUND));
        Inventory inventory = "CLOSED".equals(station.status())
                ? null
                : repository.inventories(List.of(stationId)).get(stationId);
        return mapper.toResult(station, StationInventoryView.from(station.status(), inventory));
    }
}
