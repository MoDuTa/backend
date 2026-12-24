package com.moduta.billing.infra.client.tenant;

import com.moduta.billing.application.port.TenantPort;
import com.moduta.billing.domain.copy.TenantName;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import com.moduta.billing.infra.client.tenant.dto.TenantListClientResponse;
import com.moduta.billing.infra.client.tenant.dto.TenantStatusClientResponse;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.tenant.TenantReservation;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** tenant의 지자체 상태·이름 조회(API-TNT-29·30). */
@Component
@RequiredArgsConstructor
class TenantClientAdapter implements TenantPort {

    private final TenantClient client;

    @Override
    public List<TenantName> listNames() {
        TenantListClientResponse data = client.listTenants().data();
        @Nullable Integer totalCount = data.getTotalCount();
        @Nullable List<TenantListClientResponse.Tenant> tenants = data.getTenants();
        if (tenants == null || totalCount == null || totalCount != tenants.size()) {
            throw new IllegalArgumentException("지자체 목록이 전체가 아닙니다: " + totalCount);
        }
        return tenants.stream()
                .map(tenant -> TenantName.of(tenant.getTenantId(), tenant.getTenantName(), tenant.getInfoChangeNo()))
                .toList();
    }

    @Override
    public Optional<TenantStatusUpdate> findStatus(String tenantId) {
        TenantStatusClientResponse data;
        try {
            data = client.getStatus(tenantId).data();
        } catch (RemoteCallException e) {
            if (e.hasCode("TNT_TENANT_NOT_FOUND")) {
                return Optional.empty();
            }
            throw e;
        }
        if (!tenantId.equals(data.getTenantId())) {
            throw new IllegalArgumentException("다른 지자체의 상태가 왔습니다: " + data.getTenantId());
        }
        return Optional.of(TenantStatusUpdate.fromSource(
                tenantId,
                data.getLatestChangeNo(),
                TenantStatusUpdate.applied(
                        data.getAppliedNo(),
                        data.getOperationStatus(),
                        data.getAppliedAt(),
                        isPurchaseAllowed(data.getFlags())),
                toReservation(data.getReservation())));
    }

    private static @Nullable TenantReservation<Boolean> toReservation(
            TenantStatusClientResponse.@Nullable Reservation reservation) {
        return reservation == null
                ? null
                : TenantStatusUpdate.reservation(
                        reservation.getReservationNo(),
                        reservation.getTargetStatus(),
                        reservation.getEffectiveAt(),
                        isPurchaseAllowed(reservation.getFlags()));
    }

    private static @Nullable Boolean isPurchaseAllowed(TenantStatusClientResponse.@Nullable Flags flags) {
        return flags == null ? null : flags.getPurchaseAllowed();
    }
}
