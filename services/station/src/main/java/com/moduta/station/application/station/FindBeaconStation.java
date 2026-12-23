package com.moduta.station.application.station;

import static com.moduta.station.domain.StationErrorCode.STN_INVALID_INPUT;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.application.station.dto.StationSnapshotResult;
import com.moduta.station.application.station.mapper.StationSnapshotResultMapper;
import com.moduta.station.domain.station.StationSnapshotRepository;
import java.util.List;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-STN-11 사본 대조용 조회. API-STN-17 지역 Rental에 이 비콘이 현재 설치된 지점만 제공한다. */
@Service
@RequiredArgsConstructor
public class FindBeaconStation {
    private static final Pattern BEACON = Pattern.compile("(?!000)[0-9]{3}-\\S{1,36}", Pattern.UNICODE_CHARACTER_CLASS);
    private final StationSnapshotRepository repository;
    private final StationSnapshotResultMapper mapper;
    private final DeploymentNames deployment;

    public List<StationSnapshotResult> execute(String beaconId) {
        if (!BEACON.matcher(beaconId).matches()) throw new BusinessException(STN_INVALID_INPUT);
        if (!beaconId.startsWith(deployment.tenantId().orElseThrow().value() + "-")) return List.of();
        return mapper.toSnapshots(repository.byInstalledBeacon(beaconId));
    }
}
