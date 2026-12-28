package com.moduta.mileage.infra.client.tenant;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.mileage.application.port.TenantPort;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/** F-MIL-05 API-TNT-29·31 호출 어댑터. 무응답·503·403·404·형식 오류는 기존 사본/이력을 유지하도록 empty를 반환한다. */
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
                log.warn("API-TNT-29 응답 본문이 비어 있습니다 tenantId={}", tenantId);
                return Optional.empty();
            }
            JsonNode data = root.path("data");
            if (!tenantId.equals(data.path("tenantId").asString(""))) {
                log.warn(
                        "API-TNT-29 지자체 불일치 expected={} actual={}",
                        tenantId,
                        data.path("tenantId").asString(""));
                return Optional.empty();
            }
            return parseSnapshot(data);
        } catch (RemoteCallException e) {
            log.warn("API-TNT-29 조회 실패 tenantId={} status={} code={}", tenantId, e.getStatus(), e.getCode());
            return Optional.empty();
        } catch (RestClientException | HttpMessageConversionException e) {
            log.warn("API-TNT-29 통신 실패 tenantId={}: {}", tenantId, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Optional<TenantHistoryPage> fetchStatusHistories(String tenantId, @Nullable Long afterAppliedNo) {
        try {
            JsonNode root = client.getStatusHistories(tenantId, afterAppliedNo);
            if (root == null || !root.path("data").isObject()) {
                log.warn("API-TNT-31 응답 본문이 비어 있습니다 tenantId={}", tenantId);
                return Optional.empty();
            }
            JsonNode data = root.path("data");
            if (!tenantId.equals(data.path("tenantId").asString(""))) {
                log.warn(
                        "API-TNT-31 지자체 불일치 expected={} actual={}",
                        tenantId,
                        data.path("tenantId").asString(""));
                return Optional.empty();
            }
            return parseHistoryPage(data);
        } catch (RemoteCallException e) {
            log.warn("API-TNT-31 조회 실패 tenantId={} status={} code={}", tenantId, e.getStatus(), e.getCode());
            return Optional.empty();
        } catch (RestClientException | HttpMessageConversionException e) {
            log.warn("API-TNT-31 통신 실패 tenantId={}: {}", tenantId, e.getMessage());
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

        JsonNode rentalAllowedNode = data.path("flags").path("isRentalAllowed");
        boolean earnAllowed =
                rentalAllowedNode.isBoolean() ? rentalAllowedNode.asBoolean() : operationStatus == TenantStatus.ACTIVE;

        Long reservationNo = null;
        TenantStatus scheduledStatus = null;
        Boolean scheduledEarnAllowed = null;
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
                JsonNode resFlag = reservation.path("flags").path("isRentalAllowed");
                scheduledEarnAllowed =
                        resFlag.isBoolean() ? resFlag.asBoolean() : scheduledStatus == TenantStatus.ACTIVE;
            } catch (IllegalArgumentException | DateTimeException e) {
                return Optional.empty();
            }
        }

        return Optional.of(new TenantStatusSnapshot(
                operationStatus,
                earnAllowed,
                appliedNoNode.asLong(),
                appliedAt,
                latestChangeNoNode.asLong(),
                reservationNo,
                scheduledStatus,
                scheduledEarnAllowed,
                scheduledAt));
    }

    private static Optional<TenantHistoryPage> parseHistoryPage(JsonNode data) {
        JsonNode itemsNode = data.path("histories");
        if (!itemsNode.isArray()) {
            return Optional.empty();
        }
        List<TenantHistoryItem> items = new ArrayList<>(itemsNode.size());
        for (JsonNode item : itemsNode) {
            JsonNode appliedNoNode = item.path("appliedNo");
            String statusText = textOrNull(item, "operationStatus");
            String appliedAtText = textOrNull(item, "appliedAt");
            if (!appliedNoNode.isIntegralNumber() || statusText == null || appliedAtText == null) {
                return Optional.empty();
            }
            TenantStatus status;
            Instant appliedAt;
            try {
                status = TenantStatus.valueOf(statusText);
                appliedAt = OffsetDateTime.parse(appliedAtText).toInstant().truncatedTo(ChronoUnit.MICROS);
            } catch (IllegalArgumentException | DateTimeException e) {
                return Optional.empty();
            }
            JsonNode prevNode = item.path("previousAppliedNo");
            Long prevAppliedNo;
            if (prevNode.isMissingNode() || prevNode.isNull()) {
                prevAppliedNo = null;
            } else if (prevNode.isIntegralNumber()) {
                prevAppliedNo = prevNode.asLong();
            } else {
                return Optional.empty();
            }
            items.add(new TenantHistoryItem(
                    appliedNoNode.asLong(), prevAppliedNo, status, status == TenantStatus.ACTIVE, appliedAt));
        }

        JsonNode completeNode = data.path("isComplete");
        if (!completeNode.isBoolean()) {
            return Optional.empty();
        }
        boolean complete = completeNode.asBoolean();
        JsonNode incompleteNode = data.path("incompleteAfterAppliedNo");
        Long incompleteAfter = incompleteNode.isIntegralNumber() ? incompleteNode.asLong() : null;
        JsonNode nextNode = data.path("nextAfterAppliedNo");
        Long nextAfter = nextNode.isIntegralNumber() ? nextNode.asLong() : null;

        return Optional.of(new TenantHistoryPage(List.copyOf(items), complete, incompleteAfter, nextAfter));
    }

    private static @Nullable String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}
