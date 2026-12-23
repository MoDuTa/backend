package com.moduta.station.application.map;

import static com.moduta.station.domain.StationErrorCode.STN_MAP_UNAVAILABLE;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.map.dto.ListPublicStationsResult;
import com.moduta.station.application.map.mapper.PublicStationResultMapper;
import com.moduta.station.domain.station.AdminStationReadRepository;
import com.moduta.station.domain.station.PublicStationReadRepository;
import com.moduta.station.domain.station.PublicStationReadRepository.Point;
import com.moduta.station.domain.station.PublicStationReadRepository.Region;
import com.moduta.station.domain.station.StationInventoryView;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/** F-STN-01 시민 지도에서 대여소 찾기. 공개 여부를 먼저 확인하고 한 시점의 지역·지점·재고를 읽는다. */
@Component
@RequiredArgsConstructor
class PublicStationReader {
    private final MapVisibility visibility;
    private final DeploymentNames names;
    private final PlatformTransactionManager transactions;
    private final PublicStationReadRepository stations;
    private final AdminStationReadRepository inventories;
    private final PublicStationResultMapper mapper;

    <T> T read(boolean detail, Function<Region, T> query) {
        try {
            String guide = visibility.execute(detail);
            String tenantId = names.tenantId().orElseThrow().value();
            var read = new TransactionTemplate(transactions);
            read.setReadOnly(true);
            read.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
            return Objects.requireNonNull(read.execute(tx -> query.apply(stations.region(tenantId, guide))));
        } catch (DataAccessException | TransactionException e) {
            throw new BusinessException(STN_MAP_UNAVAILABLE);
        }
    }

    List<ListPublicStationsResult.Point> points(List<Point> stations, Region region) {
        var copies =
                inventories.inventories(stations.stream().map(Point::stationId).toList());
        return stations.stream()
                .map(station -> mapper.toResult(
                        station, region, StationInventoryView.from(station.status(), copies.get(station.stationId()))))
                .toList();
    }
}
