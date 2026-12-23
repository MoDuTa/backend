package com.moduta.rental.regional.infra.client.policy;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.RemoteCallException;
import com.moduta.rental.regional.application.port.PolicyPort;
import com.moduta.rental.regional.domain.copy.PolicySnapshot;
import com.moduta.rental.regional.domain.copy.PolicyVersion;
import com.moduta.rental.regional.infra.client.policy.dto.PolicyChangeOrderClientResponse;
import com.moduta.rental.regional.infra.client.policy.dto.PolicySnapshotClientResponse;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** policy의 사본 대조·복구용 조회(API-POL-18·19). */
@Component
@RequiredArgsConstructor
class PolicyClientAdapter implements PolicyPort {

    private final PolicyClient client;
    private final DeploymentNames names;

    @Override
    public long getLastChangeNo() {
        String tenantId = tenantId();
        List<PolicyChangeOrderClientResponse> rows;
        try {
            rows = client.listChangeOrders(tenantId).data();
        } catch (RemoteCallException e) {
            if (e.hasCode("POL_TENANT_NOT_FOUND")) {
                return 0;
            }
            throw e;
        }
        return rows.stream()
                .filter(row -> tenantId.equals(row.getTenantId()))
                .map(PolicyChangeOrderClientResponse::getLastChangeNo)
                .filter(Objects::nonNull)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("정책의 마지막 변경 순서에 자기 지자체가 없습니다"));
    }

    @Override
    public PolicySnapshot getSnapshot() {
        PolicySnapshotClientResponse data = client.getSnapshot(tenantId()).data();
        @Nullable Long lastChangeNo = data.getLastChangeNo();
        @Nullable List<PolicySnapshotClientResponse.Version> planned = data.getPlannedVersions();
        if (!tenantId().equals(data.getTenantId()) || lastChangeNo == null || lastChangeNo < 1 || planned == null) {
            throw new IllegalArgumentException("정책 전체의 값이 계약과 다릅니다: " + lastChangeNo);
        }
        PolicySnapshotClientResponse.@Nullable Version current = data.getCurrentVersion();
        return new PolicySnapshot(
                lastChangeNo,
                current == null ? null : toVersion(current),
                planned.stream().map(PolicyClientAdapter::toVersion).toList());
    }

    private static PolicyVersion toVersion(PolicySnapshotClientResponse.Version version) {
        return PolicyVersion.of(
                version.getVersionId(),
                version.getChangeNo(),
                version.getEffectiveAt(),
                version.getChargeUnitMinutes(),
                version.getUnitFee(),
                version.getGraceMinutes(),
                version.getFeeCap(),
                version.getTheftHours(),
                version.getLossHours());
    }

    private String tenantId() {
        return names.tenantId().orElseThrow().value();
    }
}
