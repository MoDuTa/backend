package com.moduta.statistics.infra.client.tenant;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.common.tenant.TenantStatus;
import com.moduta.statistics.application.port.TenantHistoryPort;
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

/** F-STT-03·04 API-TNT-31 호출 어댑터. 무응답·503·403·404·형식 오류는 확인 번호를 유지하도록 empty를 반환한다. */
@Component
@RequiredArgsConstructor
class TenantClientAdapter implements TenantHistoryPort {

    private static final Logger log = LoggerFactory.getLogger(TenantClientAdapter.class);

    private final TenantClient client;

    @Override
    public Optional<TenantHistoryPage> fetchStatusHistories(String tenantId, long afterAppliedNo) {
        try {
            JsonNode root = client.getStatusHistories(tenantId, afterAppliedNo);
            if (root == null || !root.path("data").isObject()) {
                log.warn("API-TNT-31 응답 본문이 비어 있습니다: tenantId={}", tenantId);
                return Optional.empty();
            }
            JsonNode data = root.path("data");
            if (!tenantId.equals(data.path("tenantId").asString(""))) {
                log.warn(
                        "API-TNT-31 지자체 불일치: expected={}, actual={}",
                        tenantId,
                        data.path("tenantId").asString(""));
                return Optional.empty();
            }
            return parseHistoryPage(data);
        } catch (RemoteCallException e) {
            log.warn("API-TNT-31 조회 실패: tenantId={}, status={}, code={}", tenantId, e.getStatus(), e.getCode());
            return Optional.empty();
        } catch (RestClientException | HttpMessageConversionException e) {
            log.warn("API-TNT-31 통신 실패: tenantId={}, reason={}", tenantId, e.getMessage());
            return Optional.empty();
        }
    }

    private static Optional<TenantHistoryPage> parseHistoryPage(JsonNode data) {
        JsonNode completeNode = data.path("isComplete");
        JsonNode itemsNode = data.path("histories");
        if (!completeNode.isBoolean() || !itemsNode.isArray()) {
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

            JsonNode prevNode = item.path("previousAppliedNo");
            Long prevAppliedNo;
            if (prevNode.isMissingNode() || prevNode.isNull()) {
                prevAppliedNo = null;
            } else if (prevNode.isIntegralNumber()) {
                prevAppliedNo = prevNode.asLong();
            } else {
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
            items.add(new TenantHistoryItem(appliedNoNode.asLong(), prevAppliedNo, status, appliedAt));
        }

        boolean complete = completeNode.asBoolean();
        JsonNode incompleteNode = data.path("incompleteAfterAppliedNo");
        Long incompleteAfter;
        if (incompleteNode.isMissingNode() || incompleteNode.isNull()) {
            incompleteAfter = null;
        } else if (incompleteNode.isIntegralNumber()) {
            incompleteAfter = incompleteNode.asLong();
        } else {
            return Optional.empty();
        }
        if (!complete && (incompleteAfter == null || incompleteAfter < 0L)) {
            return Optional.empty();
        }

        return Optional.of(new TenantHistoryPage(List.copyOf(items), complete, incompleteAfter));
    }

    private static @Nullable String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }
}
