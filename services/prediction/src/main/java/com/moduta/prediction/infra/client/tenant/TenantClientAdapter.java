package com.moduta.prediction.infra.client.tenant;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.tenant.TenantStatusChange;
import com.moduta.prediction.application.port.TenantPort;
import com.moduta.prediction.domain.copy.TenantStatusUpdate;
import com.moduta.prediction.infra.client.tenant.dto.TenantStatusClientResponse;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** tenant의 지자체 최신 상태 확인(API-TNT-29). */
@Component
@RequiredArgsConstructor
class TenantClientAdapter implements TenantPort {

    private final TenantClient client;
    private final DeploymentNames names;

    @Override
    public TenantStatusChange<Boolean> getStatus() {
        String tenantId = names.tenantId().orElseThrow().value();
        TenantStatusClientResponse data = client.getStatus(tenantId).data();
        if (!tenantId.equals(data.getTenantId())) {
            throw new IllegalArgumentException("다른 지자체의 상태가 왔습니다: " + data.getTenantId());
        }
        TenantStatusClientResponse.@Nullable Reservation reservation = data.getReservation();
        return TenantStatusUpdate.fromSource(
                data.getLatestChangeNo(),
                TenantStatusUpdate.applied(data.getAppliedNo(), data.getOperationStatus(), data.getAppliedAt()),
                reservation == null
                        ? null
                        : TenantStatusUpdate.reservation(
                                reservation.getReservationNo(),
                                reservation.getTargetStatus(),
                                reservation.getEffectiveAt()));
    }
}
