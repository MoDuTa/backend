package com.moduta.billing.infra.client.policy;

import com.moduta.billing.application.port.PolicyPort;
import com.moduta.billing.domain.copy.PassProduct;
import com.moduta.billing.domain.copy.PolicySnapshot;
import com.moduta.billing.domain.copy.PolicyVersion;
import com.moduta.billing.infra.client.policy.dto.PolicyChangeOrderClientResponse;
import com.moduta.billing.infra.client.policy.dto.PolicySnapshotClientResponse;
import com.moduta.common.core.error.RemoteCallException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** policy의 사본 대조·복구용 조회(API-POL-18·19). */
@Component
@RequiredArgsConstructor
class PolicyClientAdapter implements PolicyPort {

    private final PolicyClient client;

    @Override
    public Map<String, Long> listLastChangeNos() {
        Map<String, Long> lastChangeNos = new LinkedHashMap<>();
        for (PolicyChangeOrderClientResponse row : client.listChangeOrders().data()) {
            @Nullable String tenantId = row.getTenantId();
            @Nullable Long lastChangeNo = row.getLastChangeNo();
            if (tenantId == null || lastChangeNo == null || lastChangeNo < 1) {
                throw new IllegalArgumentException("정책의 변경 순서 목록이 계약과 다릅니다: " + tenantId);
            }
            lastChangeNos.put(tenantId, lastChangeNo);
        }
        return lastChangeNos;
    }

    @Override
    public Optional<PolicySnapshot> findSnapshot(String tenantId) {
        PolicySnapshotClientResponse data;
        try {
            data = client.getSnapshot(tenantId).data();
        } catch (RemoteCallException e) {
            if (e.hasCode("POL_TENANT_NOT_FOUND")) {
                return Optional.empty();
            }
            throw e;
        }
        @Nullable Long lastChangeNo = data.getLastChangeNo();
        @Nullable List<PolicySnapshotClientResponse.Version> planned = data.getPlannedVersions();
        if (!tenantId.equals(data.getTenantId()) || lastChangeNo == null || lastChangeNo < 1 || planned == null) {
            throw new IllegalArgumentException("정책 전체의 값이 계약과 다릅니다: " + tenantId);
        }
        PolicySnapshotClientResponse.@Nullable Version current = data.getCurrentVersion();
        return Optional.of(new PolicySnapshot(
                lastChangeNo,
                current == null ? null : toVersion(current),
                planned.stream().map(PolicyClientAdapter::toVersion).toList()));
    }

    private static PolicyVersion toVersion(PolicySnapshotClientResponse.Version version) {
        @Nullable List<PolicySnapshotClientResponse.Product> products = version.getProducts();
        return PolicyVersion.of(
                version.getVersionId(),
                version.getChangeNo(),
                version.getEffectiveAt(),
                version.getRefundDays(),
                version.getRefundType(),
                products == null
                        ? null
                        : products.stream().map(PolicyClientAdapter::toProduct).toList());
    }

    private static PassProduct toProduct(PolicySnapshotClientResponse.Product product) {
        return PassProduct.of(
                product.getProductCode(),
                product.getProductName(),
                product.getPrice(),
                product.getRideMinutes(),
                product.getValidityDays(),
                product.getSaleStatus());
    }
}
