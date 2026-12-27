package com.moduta.bike.application;

import static com.moduta.bike.domain.BikeError.*;

import com.moduta.bike.application.port.BikeAssetEvents;
import com.moduta.bike.domain.BikeNumber;
import com.moduta.bike.domain.DeviceBindings;
import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.response.ApiResponse;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.persistence.idempotency.IdempotentResponse;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** F-BIK-03 단말 변경 공통 검증 및 버전별 사본 발행. */
@Service
@RequiredArgsConstructor
class DeviceChanges {
    private final DeviceBindings bindings;
    private final BikeAssetEvents events;
    private final DeploymentNames deployment;
    private final DatabaseTime databaseTime;

    OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.ofHours(9));
    }

    void changed(String bikeNo, OffsetDateTime now) {
        bindings.advance(bikeNo, now);
        events.changed(bikeNo, now);
    }

    void requireLocal(String bikeNo) {
        if (!BikeNumber.isLocalNumber(
                bikeNo, deployment.tenantId().orElseThrow().value())) throw new BusinessException(BIK_NOT_FOUND);
    }

    static IdempotentResponse ok(Object response) {
        return IdempotentResponse.confirmed(200, ApiResponse.of(response));
    }
}
