package com.moduta.rental.regional.infra.client.tenant;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.domain.copy.TenantStatusUpdate;
import com.moduta.rental.regional.infra.client.tenant.dto.TenantStatusClientResponse;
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
    public TenantStatusUpdate getStatus(@Nullable Long reservationNo) {
        String tenantId = names.tenantId().orElseThrow().value();
        TenantStatusClientResponse data =
                client.getStatus(tenantId, reservationNo).data();
        if (!tenantId.equals(data.getTenantId())) {
            throw new IllegalArgumentException("다른 지자체의 상태가 왔습니다: " + data.getTenantId());
        }
        return TenantStatusUpdate.fromSource(
                data.getLatestChangeNo(),
                TenantStatusUpdate.applied(
                        data.getAppliedNo(),
                        data.getOperationStatus(),
                        data.getAppliedAt(),
                        isRentalAllowed(data.getFlags())),
                toReservation(data.getReservation()),
                data.getCleanupCompletedAt());
    }

    private static @Nullable TenantReservation<Boolean> toReservation(
            TenantStatusClientResponse.@Nullable Reservation reservation) {
        return reservation == null
                ? null
                : TenantStatusUpdate.reservation(
                        reservation.getReservationNo(),
                        reservation.getTargetStatus(),
                        reservation.getEffectiveAt(),
                        isRentalAllowed(reservation.getFlags()));
    }

    private static @Nullable Boolean isRentalAllowed(TenantStatusClientResponse.@Nullable Flags flags) {
        return flags == null ? null : flags.getRentalAllowed();
    }
}
