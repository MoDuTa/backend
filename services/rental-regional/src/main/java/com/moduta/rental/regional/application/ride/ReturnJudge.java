package com.moduta.rental.regional.application.ride;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.rental.regional.domain.copy.BeaconStation;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.device.LockRecord;
import com.moduta.rental.regional.domain.device.StatusReport.BeaconId;
import com.moduta.rental.regional.domain.lock.ReturnVerdict;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** 대여소 사본으로 반납할 수 있는지 판정한다(R-RNT-09). station에 묻지 않는다. */
@Component
@RequiredArgsConstructor
class ReturnJudge {

    private final StationCopyRepository stations;
    private final DeploymentNames names;

    ReturnVerdict judge(LockRecord lock) {
        @Nullable BeaconId beacon = lock.beacon();
        String tenantId = names.tenantId().orElseThrow().value();
        @Nullable String ownBeaconId = beacon != null && beacon.tenantId().equals(tenantId) ? beacon.beaconId() : null;
        @Nullable
        BeaconStation station =
                ownBeaconId == null ? null : stations.findByBeacon(ownBeaconId).orElse(null);
        return ReturnVerdict.of(lock, ownBeaconId, station);
    }
}
