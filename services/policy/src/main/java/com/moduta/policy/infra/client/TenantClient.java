package com.moduta.policy.infra.client;

import com.moduta.common.core.response.ApiResponse;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.service.annotation.GetExchange;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ValueDeserializer;
import tools.jackson.databind.annotation.JsonDeserialize;

/** F-POL-01 공개 문서, F-POL-04 가입 제시 목록, F-POL-07 정책 저장 직전 최신 상태, F-POL-16 종료 대조 */
public interface TenantClient {
    record Selection(int totalCount, List<Local> tenants, Instant checkedAt) {}

    record Local(String tenantId, String tenantName) {}

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    record Reservation(
            String targetStatus,
            @JsonDeserialize(using = Timestamp.class) Instant effectiveAt,

            @JsonDeserialize(using = Sequence.class) @Nullable
            Long reservationNo) {
        public Reservation(String targetStatus, Instant effectiveAt) {
            this(targetStatus, effectiveAt, null);
        }
    }

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    record Directory(
            @JsonDeserialize(using = Sequence.class) long totalCount,
            List<Entry> tenants,
            @JsonDeserialize(using = Timestamp.class) Instant checkedAt) {}

    record Entry(
            @JsonDeserialize(using = Text.class) String tenantId,
            @JsonDeserialize(using = Text.class) String tenantName,
            @JsonDeserialize(using = Sequence.class) long infoChangeNo) {}

    @GetExchange("/internal/tenant/tenants")
    ApiResponse<Directory> directory();

    @com.fasterxml.jackson.annotation.JsonIgnoreProperties(ignoreUnknown = true)
    record Status(
            @JsonDeserialize(using = Text.class) String tenantId,
            String operationStatus,
            @Nullable JsonNode flags,
            @Nullable Reservation reservation,

            @JsonDeserialize(using = Timestamp.class) @Nullable
            Instant checkedAt,

            @JsonDeserialize(using = Sequence.class) @Nullable
            Long latestChangeNo,

            @JsonDeserialize(using = Sequence.class) @Nullable
            Long appliedNo,

            @JsonDeserialize(using = Timestamp.class) @Nullable
            Instant appliedAt,

            @JsonDeserialize(using = Timestamp.class) @Nullable
            Instant endedAt) {
        public Status(
                String tenantId,
                String operationStatus,
                @Nullable JsonNode flags,
                @Nullable Reservation reservation,
                @Nullable Instant checkedAt) {
            this(tenantId, operationStatus, flags, reservation, checkedAt, null, null, null, null);
        }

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

    // API-TNT-29·30의 이름과 순서를 비교하기 전에 숫자→문자열, 소수→정수 자동 변환을 막는다.
    final class Text extends ValueDeserializer<String> {
        @Override
        public String deserialize(JsonParser p, DeserializationContext context) {
            if (!p.hasToken(JsonToken.VALUE_STRING)) return context.reportInputMismatch(String.class, "문자열이 필요합니다.");
            return p.getString();
        }
    }

    final class Sequence extends ValueDeserializer<Long> {
        @Override
        public Long deserialize(JsonParser p, DeserializationContext context) {
            if (!p.hasToken(JsonToken.VALUE_NUMBER_INT)) return context.reportInputMismatch(Long.class, "정수가 필요합니다.");
            return p.getLongValue();
        }
    }

    final class Timestamp extends ValueDeserializer<Instant> {
        @Override
        public Instant deserialize(JsonParser p, DeserializationContext context) {
            if (!p.hasToken(JsonToken.VALUE_STRING))
                return context.reportInputMismatch(Instant.class, "시각 문자열이 필요합니다.");
            return context.readValue(p, Instant.class);
        }
    }
}
