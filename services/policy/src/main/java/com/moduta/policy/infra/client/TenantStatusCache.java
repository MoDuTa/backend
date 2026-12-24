package com.moduta.policy.infra.client;

import com.moduta.common.tenant.TenantStatus;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-01 공개 문서 조회용 지자체 상태. F-TNT-13의 현재 상태만 참고하고 예정은 적용하지 않는다. */
@Component
@RequiredArgsConstructor
public class TenantStatusCache {
    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public Optional<TenantStatus> read(String id) {
        try {
            var raw = redis.opsForValue().get("tenant:status:" + id);
            if (raw == null) return Optional.empty();
            var data = json.readTree(raw);
            var applied = data.path("appliedNo");
            var latest = data.path("latestChangeNo");
            if (!id.equals(data.path("tenantId").asString(""))
                    || !applied.isIntegralNumber()
                    || !latest.isIntegralNumber()
                    || !applied.canConvertToLong()
                    || !latest.canConvertToLong()
                    || applied.asLong() < 1
                    || latest.asLong() < applied.asLong()) return Optional.empty();
            var status = TenantStatus.valueOf(data.path("operationStatus").asString(""));
            return consistent(status, data.path("flags"), false) ? Optional.of(status) : Optional.empty();
        } catch (DataAccessException | JacksonException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    // R-TNT-01. 종료 후 지도 노출은 최초 활성화 이력과 정리 완료 여부에 따라 달라진다.
    public static boolean consistent(TenantStatus status, JsonNode flags, boolean ending) {
        boolean active = status == TenantStatus.ACTIVE;
        boolean operating = active || status == TenantStatus.PAUSED;
        boolean managed = operating || status == TenantStatus.READY;
        return matches(flags, "isSelectable", active)
                && matches(flags, "isPurchaseAllowed", active)
                && matches(flags, "isRentalAllowed", active)
                && matches(flags, "isPolicySaveAllowed", managed)
                && matches(flags, "isAccountManageAllowed", managed)
                && matches(flags, "isAssetRegistrationAllowed", managed && !ending)
                && (status == TenantStatus.ENDED
                        ? flags.path("isMapVisible").isBoolean()
                        : matches(flags, "isMapVisible", operating));
    }

    private static boolean matches(JsonNode flags, String field, boolean expected) {
        var value = flags.path(field);
        return value.isBoolean() && value.asBoolean() == expected;
    }
}
