package com.moduta.policy.infra.client;

import com.moduta.common.tenant.TenantStatus;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** F-POL-01 공개 문서 조회, F-POL-02 판매 중 이용권 확인용 지자체 상태. F-TNT-13의 현재 상태만 참고하고 예정은 적용하지 않는다. */
@Component
@RequiredArgsConstructor
public class TenantStatusCache {
    private final StringRedisTemplate redis;
    private final JsonMapper json;

    public record SaleStatus(
            TenantStatus status,
            boolean purchaseAllowed,
            @Nullable Instant endedAt) {}

    public Optional<TenantStatus> read(String id) {
        return readForSale(id).map(SaleStatus::status);
    }

    public Optional<SaleStatus> readForSale(String id) {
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
            var flags = data.path("flags");
            if (!consistent(status, flags, false)) return Optional.empty();
            var end = data.path("endedAt");
            Instant endedAt = end.isMissingNode() || end.isNull() ? null : Instant.parse(end.asString(""));
            if ((status == TenantStatus.ENDED) != (endedAt != null)) return Optional.empty();
            return Optional.of(
                    new SaleStatus(status, flags.path("isPurchaseAllowed").asBoolean(), endedAt));
        } catch (DataAccessException | JacksonException | IllegalArgumentException | DateTimeParseException e) {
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
