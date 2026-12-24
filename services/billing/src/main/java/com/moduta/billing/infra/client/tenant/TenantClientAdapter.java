package com.moduta.billing.infra.client.tenant;

import com.moduta.billing.application.port.TenantPort;
import com.moduta.billing.domain.copy.ListedTenant;
import com.moduta.billing.domain.copy.TenantName;
import com.moduta.billing.domain.copy.TenantStatusUpdate;
import com.moduta.billing.infra.client.tenant.dto.TenantListClientResponse;
import com.moduta.billing.infra.client.tenant.dto.TenantStatusClientResponse;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.tenant.TenantReservation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** tenant의 지자체 상태·이름 조회(API-TNT-29·30). */
@Slf4j
@Component
@RequiredArgsConstructor
class TenantClientAdapter implements TenantPort {

    private final TenantClient client;

    @Override
    public List<ListedTenant> listTenants() {
        TenantListClientResponse data = client.listTenants().data();
        @Nullable Integer totalCount = data.getTotalCount();
        @Nullable List<TenantListClientResponse.Tenant> tenants = data.getTenants();
        if (tenants == null || totalCount == null || totalCount != tenants.size()) {
            throw new IllegalArgumentException("지자체 목록이 전체가 아닙니다: " + totalCount);
        }
        List<ListedTenant> listed = new ArrayList<>();
        for (TenantListClientResponse.Tenant tenant : tenants) {
            @Nullable String tenantId = tenant.getTenantId();
            if (tenantId == null) {
                log.warn("지자체 번호가 없는 줄은 건너뛰고 나머지를 맞춥니다");
                continue;
            }
            listed.add(new ListedTenant(tenantId, toName(tenantId, tenant)));
        }
        return listed;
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

    private static @Nullable TenantName toName(String tenantId, TenantListClientResponse.Tenant tenant) {
        try {
            return TenantName.of(tenantId, tenant.getTenantName(), tenant.getInfoChangeNo());
        } catch (IllegalArgumentException e) {
            log.warn("이름은 지금 사본을 두고 상태만 맞춥니다: {}", tenantId, e);
            return null;
        }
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
