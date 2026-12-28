package com.moduta.report.infra.client.tenant;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.report.application.port.TenantPort;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/** F-RPT-08 API-TNT-29 호출 어댑터. 무응답·503·403·404·형식 오류는 사본을 유지하도록 empty를 반환한다. */
@Component
@RequiredArgsConstructor
class TenantClientAdapter implements TenantPort {

    private static final Logger log = LoggerFactory.getLogger(TenantClientAdapter.class);

    private final TenantClient client;

    @Override
    public Optional<TenantStatusSnapshot> fetchStatus(String tenantId) {
        try {
            JsonNode root = client.getStatus(tenantId);
            if (root == null || !root.path("data").isObject()) {
                log.warn("tenant 최신 상태 응답 본문이 비어 있습니다 tenantId={}", tenantId);
                return Optional.empty();
            }
            JsonNode data = root.path("data");
            if (!tenantId.equals(data.path("tenantId").asString(""))) {
                log.warn(
                        "tenant 최신 상태 응답 지자체 불일치 expected={} actual={}",
                        tenantId,
                        data.path("tenantId").asString(""));
                return Optional.empty();
            }
            return parseSnapshot(data);
        } catch (RemoteCallException e) {
            log.warn("tenant 최신 상태 조회 실패 tenantId={} status={} code={}", tenantId, e.getStatus(), e.getCode());
            return Optional.empty();
        } catch (RestClientException | HttpMessageConversionException e) {
            log.warn("tenant 최신 상태 조회 통신 실패 tenantId={}: {}", tenantId, e.getMessage());
            return Optional.empty();
        }
    }

    private static Optional<TenantStatusSnapshot> parseSnapshot(JsonNode data) {
        String statusText = textOrNull(data, "operationStatus");
        String appliedAtText = textOrNull(data, "appliedAt");
        JsonNode appliedNoNode = data.path("appliedNo");
        JsonNode latestChangeNoNode = data.path("latestChangeNo");
        if (statusText == null
                || appliedAtText == null
                || !appliedNoNode.isIntegralNumber()
                || !latestChangeNoNode.isIntegralNumber()) {
            return Optional.empty();
        }

        TenantStatus operationStatus;
        Instant appliedAt;
        try {
            operationStatus = TenantStatus.valueOf(statusText);
            appliedAt = OffsetDateTime.parse(appliedAtText).toInstant().truncatedTo(ChronoUnit.MICROS);
        } catch (IllegalArgumentException | DateTimeException e) {
            return Optional.empty();
        }

        Long reservationNo = null;
        TenantStatus scheduledStatus = null;
        Instant scheduledAt = null;
        JsonNode reservation = data.path("reservation");
        if (reservation.isObject()) {
            JsonNode resNoNode = reservation.path("reservationNo");
            String targetStatusText = textOrNull(reservation, "targetStatus");
            String effectiveAtText = textOrNull(reservation, "effectiveAt");
            if (!resNoNode.isIntegralNumber() || targetStatusText == null || effectiveAtText == null) {
                return Optional.empty();
            }
            try {
                reservationNo = resNoNode.asLong();
                scheduledStatus = TenantStatus.valueOf(targetStatusText);
                scheduledAt = OffsetDateTime.parse(effectiveAtText).toInstant().truncatedTo(ChronoUnit.MICROS);
            } catch (IllegalArgumentException | DateTimeException e) {
                return Optional.empty();
            }
        }

        return Optional.of(new TenantStatusSnapshot(
                operationStatus,
                appliedNoNode.asLong(),
                appliedAt,
                latestChangeNoNode.asLong(),
                reservationNo,
                scheduledStatus,
                scheduledAt));
    }

    private static @Nullable String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}
