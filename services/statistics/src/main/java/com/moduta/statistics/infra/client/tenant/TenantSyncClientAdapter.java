package com.moduta.statistics.infra.client.tenant;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.statistics.application.port.TenantSyncPort;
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

/** F-STT-04 tenant 내부 API(API-TNT-29·30) 호출 어댑터. 무응답·오류·형식 불일치는 empty를 반환해 기존 사본을 유지한다. */
@Component
@RequiredArgsConstructor
class TenantSyncClientAdapter implements TenantSyncPort {

    private static final Logger log = LoggerFactory.getLogger(TenantSyncClientAdapter.class);

    private final TenantClient client;

    @Override
    public Optional<List<TenantInfoItem>> fetchTenantInfoList() {
        try {
            JsonNode root = client.getTenantInfoList();
            if (root == null || !root.path("data").isObject()) {
                log.warn("API-TNT-30 응답 본문이 비어 있습니다");
                return Optional.empty();
            }
            JsonNode data = root.path("data");
            JsonNode totalNode = data.path("totalCount");
            JsonNode tenantsNode = data.path("tenants");
            if (!totalNode.isIntegralNumber() || !tenantsNode.isArray()) {
                log.warn("API-TNT-30 필수 필드 형식 오류");
                return Optional.empty();
            }
            int totalCount = totalNode.asInt();
            if (totalCount < 0 || tenantsNode.size() != totalCount) {
                log.warn("API-TNT-30 totalCount 불일치: totalCount={}, actual={}", totalCount, tenantsNode.size());
                return Optional.empty();
            }
            List<TenantInfoItem> items = new ArrayList<>(tenantsNode.size());
            for (JsonNode node : tenantsNode) {
                String tenantId = textOrNull(node, "tenantId");
                String tenantName = textOrNull(node, "tenantName");
                JsonNode infoNoNode = node.path("infoChangeNo");
                if (tenantId == null
                        || !tenantId.matches("[0-9]{3}")
                        || tenantName == null
                        || !infoNoNode.isIntegralNumber()
                        || infoNoNode.asLong() < 1) {
                    log.warn("API-TNT-30 항목 형식 오류");
                    return Optional.empty();
                }
                items.add(new TenantInfoItem(tenantId, tenantName, infoNoNode.asLong()));
            }
            return Optional.of(List.copyOf(items));
        } catch (RemoteCallException e) {
            log.warn("API-TNT-30 조회 실패: status={}, code={}", e.getStatus(), e.getCode());
            return Optional.empty();
        } catch (RestClientException | HttpMessageConversionException e) {
            log.warn("API-TNT-30 통신 실패: reason={}", e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Optional<TenantStatusSnapshot> fetchTenantStatus(String tenantId) {
        try {
            JsonNode root = client.getTenantStatus(tenantId);
            if (root == null || !root.path("data").isObject()) {
                log.warn("API-TNT-29 응답 본문이 비어 있습니다: tenantId={}", tenantId);
                return Optional.empty();
            }
            JsonNode data = root.path("data");
            if (!tenantId.equals(data.path("tenantId").asString(""))) {
                log.warn(
                        "API-TNT-29 지자체 불일치: expected={}, actual={}",
                        tenantId,
                        data.path("tenantId").asString(""));
                return Optional.empty();
            }
            String statusText = textOrNull(data, "operationStatus");
            JsonNode appliedNoNode = data.path("appliedNo");
            String appliedAtText = textOrNull(data, "appliedAt");
            JsonNode latestChangeNoNode = data.path("latestChangeNo");
            if (statusText == null
                    || !appliedNoNode.isIntegralNumber()
                    || appliedAtText == null
                    || !latestChangeNoNode.isIntegralNumber()) {
                return Optional.empty();
            }
            long appliedNo = appliedNoNode.asLong();
            long latestChangeNo = latestChangeNoNode.asLong();
            if (appliedNo < 1 || latestChangeNo < appliedNo) {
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

            TenantReservation reservation = null;
            JsonNode resNode = data.path("reservation");
            if (!resNode.isMissingNode() && !resNode.isNull()) {
                if (!resNode.isObject()) {
                    return Optional.empty();
                }
                JsonNode resNoNode = resNode.path("reservationNo");
                String targetStatusText = textOrNull(resNode, "targetStatus");
                String effectiveAtText = textOrNull(resNode, "effectiveAt");
                if (!resNoNode.isIntegralNumber()
                        || resNoNode.asLong() < 1
                        || targetStatusText == null
                        || effectiveAtText == null) {
                    return Optional.empty();
                }
                try {
                    reservation = new TenantReservation(
                            resNoNode.asLong(),
                            TenantStatus.valueOf(targetStatusText),
                            OffsetDateTime.parse(effectiveAtText).toInstant().truncatedTo(ChronoUnit.MICROS));
                } catch (IllegalArgumentException | DateTimeException e) {
                    return Optional.empty();
                }
            }

            return Optional.of(
                    new TenantStatusSnapshot(tenantId, status, appliedNo, appliedAt, latestChangeNo, reservation));
        } catch (RemoteCallException e) {
            log.warn("API-TNT-29 조회 실패: tenantId={}, status={}, code={}", tenantId, e.getStatus(), e.getCode());
            return Optional.empty();
        } catch (RestClientException | HttpMessageConversionException e) {
            log.warn("API-TNT-29 통신 실패: tenantId={}, reason={}", tenantId, e.getMessage());
            return Optional.empty();
        }
    }

    private static @Nullable String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}
