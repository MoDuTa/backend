package com.moduta.station.application.beacon;

import static com.moduta.station.domain.StationErrorCode.*;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.domain.beacon.BeaconReadRepository;
import com.moduta.station.domain.beacon.BeaconReadRepository.Detail;
import com.moduta.station.domain.station.StationIds;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;

/** API-STN-09 알림에서 지정한 종료 건도 원래 대여소에서만 확인한다. */
@Service
@RequiredArgsConstructor
public class GetBeaconInstallation {
    private final BeaconReadRepository reads;
    private final DeploymentNames names;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Detail execute(String stationId, @Nullable String inspectionId) {
        if (!StationIds.isLocal(stationId, names.tenantId().orElseThrow().value()))
            throw new BusinessException(STN_STATION_NOT_FOUND);
        var site = reads.find(stationId).orElseThrow(() -> new BusinessException(STN_STATION_NOT_FOUND));
        if (inspectionId != null && !StationIds.isRequestKey(inspectionId))
            throw new BusinessException(STN_INVALID_INPUT);
        var selected = inspectionId == null
                ? null
                : reads.selected(stationId, inspectionId)
                        .orElseThrow(() -> new BusinessException(STN_INSPECTION_NOT_FOUND));
        return new Detail(reads.load(List.of(site)).getFirst(), selected);
    }
}
