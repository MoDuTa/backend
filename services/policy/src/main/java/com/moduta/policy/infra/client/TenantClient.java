package com.moduta.policy.infra.client;

import com.moduta.common.core.response.ApiResponse;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.databind.JsonNode;

/** F-POL-01 공개 문서, F-POL-04 가입 제시 목록, F-POL-07 정책 저장 직전 최신 상태 */
public interface TenantClient {
    record Selection(int totalCount, List<Local> tenants, Instant checkedAt) {}

    record Local(String tenantId, String tenantName) {}

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    record Reservation(String targetStatus, Instant effectiveAt) {}

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    record Status(
            String tenantId,
            String operationStatus,
            @Nullable JsonNode flags,
            @Nullable Reservation reservation,
            @Nullable Instant checkedAt) {
        public Status(String tenantId, String operationStatus, @Nullable JsonNode flags) {
            this(tenantId, operationStatus, flags, null, null);
        }

        // API-TNT-29만 자산 등록 가능 여부에 적용 시각을 지난 종료 예정을 반영한다.
        public boolean ending() {
            return reservation != null
                    && "ENDED".equals(reservation.targetStatus())
                    && checkedAt != null
                    && reservation.effectiveAt() != null
                    && !reservation.effectiveAt().isAfter(checkedAt);
        }

        public Status(String tenantId, String operationStatus) {
            this(tenantId, operationStatus, null);
        }
    }

    @GetExchange("/internal/tenant/selectable-tenants")
    ApiResponse<Selection> active();

    @GetExchange("/internal/tenant/tenants/{tenantId}/status")
    ApiResponse<Status> status(@PathVariable String tenantId);
}
