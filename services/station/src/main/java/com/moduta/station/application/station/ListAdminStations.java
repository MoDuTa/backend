package com.moduta.station.application.station;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.PageSlice;
import com.moduta.common.web.page.CursorCodec;
import com.moduta.station.application.station.dto.ListAdminStationsCommand;
import com.moduta.station.application.station.dto.ListAdminStationsResult;
import com.moduta.station.application.station.mapper.AdminStationReadResultMapper;
import com.moduta.station.domain.StationErrorCode;
import com.moduta.station.domain.station.AdminStationReadRepository;
import com.moduta.station.domain.station.AdminStationReadRepository.Inventory;
import com.moduta.station.domain.station.AdminStationReadRepository.Summary;
import com.moduta.station.domain.station.StationIds;
import com.moduta.station.domain.station.StationInventoryView;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. API-STN-04 관리 대여소 목록. */
@Service
@RequiredArgsConstructor
public class ListAdminStations {
    private static final Set<String> STATUSES = Set.of("WAIT_INSTALL", "OPERATING", "PAUSED", "CLOSED");
    private final AdminStationReadRepository repository;
    private final AdminStationReadResultMapper mapper;
    private final CursorCodec cursors;
    private final DeploymentNames deployment;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ListAdminStationsResult execute(ListAdminStationsCommand command) {
        String status = command.getStatus();
        Integer requestedSize = command.getSize();
        int size = requestedSize == null ? 20 : requestedSize;
        if (size < 1
                || size > 100
                || (status != null && !STATUSES.contains(status))
                || "".equals(command.getCursor())) {
            throw new BusinessException(StationErrorCode.STN_INVALID_INPUT);
        }
        String region = deployment.tenantId().orElseThrow().value();
        Object[] conditions = {"API-STN-04", region, status == null ? "ALL" : status, size};
        String after = cursors.decode(command.getCursor(), String.class, conditions);
        if (after != null && !StationIds.isLocal(after, region)) {
            throw new BusinessException(StationErrorCode.STN_INVALID_INPUT);
        }
        PageSlice<Summary, String> page =
                PageSlice.of(repository.list(status, after, size + 1), size, Summary::stationId);
        List<String> ids = page.items().stream()
                .filter(station -> !"CLOSED".equals(station.status()))
                .map(Summary::stationId)
                .toList();
        Map<String, Inventory> inventories = repository.inventories(ids);
        return ListAdminStationsResult.builder()
                .items(page.items().stream()
                        .map(station -> mapper.toResult(
                                station,
                                StationInventoryView.from(station.status(), inventories.get(station.stationId()))))
                        .toList())
                .nextCursor(cursors.encode(page.nextKey(), conditions))
                .size(page.size())
                .build();
    }
}
