package com.moduta.policy;

import com.moduta.policy.infra.client.TenantClient;
import java.time.Instant;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-01 공개 문서 조회에서 사용하는 API-TNT-29 응답. 종료와 예정이 없는 지자체만 다룬다. */
final class TenantStatusFixture {
    private TenantStatusFixture() {}

    static TenantClient.Status current(JsonMapper json, String id, String status) {
        long no = switch (status) {
            case "REGISTERED" -> 1;
            case "READY" -> 2;
            case "ACTIVE" -> 3;
            case "PAUSED" -> 4;
            default -> throw new IllegalArgumentException(status);
        };
        boolean active = status.equals("ACTIVE");
        boolean operating = active || status.equals("PAUSED");
        boolean managed = operating || status.equals("READY");
        var flags = json.createObjectNode()
                .put("isSelectable", active)
                .put("isMapVisible", operating)
                .put("isPurchaseAllowed", active)
                .put("isRentalAllowed", active)
                .put("isPolicySaveAllowed", managed)
                .put("isAccountManageAllowed", managed)
                .put("isAssetRegistrationAllowed", managed);
        Instant appliedAt = Instant.parse("2026-01-01T00:00:00Z");
        return new TenantClient.Status(id, status, flags, null, appliedAt.plusSeconds(60), no, no, appliedAt, null);
    }
}
