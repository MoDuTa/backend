package com.moduta.mileage.infra.client.rental;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.mileage.application.port.RegionalRentalPort;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.UnknownContentTypeException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * F-MIL-12 지역 rental 내부 API(API-RNT-41) 호출 어댑터.
 *
 * <p>연결 실패·타임아웃·503은 {@link FetchStatus#UNAVAILABLE}(실제 무응답)로,
 * 4xx·기타 5xx·응답 형식 오류는 {@link FetchStatus#FAILED}(해당 날짜만 보류)로 구분해 반환한다.
 */
@Component
@RequiredArgsConstructor
class RegionalRentalClientAdapter implements RegionalRentalPort {

    private static final Logger log = LoggerFactory.getLogger(RegionalRentalClientAdapter.class);
    private static final int HTTP_SERVICE_UNAVAILABLE = 503;

    private final RegionalRentalClient client;

    @Override
    public FetchResult fetchDailyRentals(
            String tenantId, String usage, LocalDate date, @Nullable String cursor, int size) {
        try {
            JsonNode root = client.getDailyRentals(tenantId, usage, date.toString(), cursor, size);
            if (root == null || !root.path("data").isObject()) {
                log.warn("API-RNT-41 응답 data가 비어 있습니다 tenantId={} usage={} date={}", tenantId, usage, date);
                return FetchResult.failed();
            }
            JsonNode data = root.path("data");
            if (!tenantId.equals(textOrNull(data, "tenantId"))) {
                log.warn("API-RNT-41 응답 tenantId 불일치 tenantId={} usage={} date={}", tenantId, usage, date);
                return FetchResult.failed();
            }
            JsonNode countNode = data.path("totalCount");
            JsonNode closedNode = data.path("isReconClosed");
            JsonNode itemsNode = data.path("items");
            if (!countNode.isIntegralNumber() || !closedNode.isBoolean() || !itemsNode.isArray()) {
                log.warn("API-RNT-41 응답 필수 필드 형식 오류 tenantId={} usage={} date={}", tenantId, usage, date);
                return FetchResult.failed();
            }
            int totalCount = countNode.asInt();
            if (totalCount < 0) {
                return FetchResult.failed();
            }
            boolean reconClosed = closedNode.asBoolean();
            JsonNode closedDateNode = data.path("reconClosedDate");
            LocalDate reconClosedDate;
            if (closedDateNode.isMissingNode() || closedDateNode.isNull()) {
                reconClosedDate = null;
            } else {
                reconClosedDate = parseLocalDate(closedDateNode);
                if (reconClosedDate == null) {
                    return FetchResult.failed();
                }
            }
            if (reconClosed && reconClosedDate == null) {
                log.warn("API-RNT-41 isReconClosed=true이나 reconClosedDate가 없습니다 tenantId={} date={}", tenantId, date);
                return FetchResult.failed();
            }

            List<DailyRentalItem> items = new ArrayList<>(itemsNode.size());
            for (JsonNode node : itemsNode) {
                if (!node.isObject()) {
                    return FetchResult.failed();
                }
                String rentalId = textOrNull(node, "rentalId");
                String userId = textOrNull(node, "userId");
                Instant startedAt = parseInstant(node.path("startedAt"));
                String rentStationId = textOrNull(node, "rentStationId");
                Instant dueAt = parseOptionalInstant(node.path("dueAt"));
                if (node.has("dueAt") && !node.path("dueAt").isNull() && dueAt == null) {
                    return FetchResult.failed();
                }
                Instant endedAt = parseInstant(node.path("endedAt"));
                String returnStationId = nullableText(node.path("returnStationId"));
                if (node.has("returnStationId") && !node.path("returnStationId").isNull() && returnStationId == null) {
                    return FetchResult.failed();
                }
                String endReason = textOrNull(node, "endReason");
                JsonNode lateNode = node.path("isLateReturn");
                JsonNode noChargeNode = node.path("isNoCharge");
                JsonNode corrNode = node.path("isCorrection");
                if (rentalId == null
                        || userId == null
                        || startedAt == null
                        || rentStationId == null
                        || endedAt == null
                        || endReason == null
                        || !lateNode.isBoolean()
                        || !corrNode.isBoolean()
                        || (!noChargeNode.isMissingNode() && !noChargeNode.isNull() && !noChargeNode.isBoolean())) {
                    log.warn("API-RNT-41 items 항목 형식 오류 tenantId={} usage={} date={}", tenantId, usage, date);
                    return FetchResult.failed();
                }
                items.add(new DailyRentalItem(
                        rentalId,
                        userId,
                        startedAt,
                        rentStationId,
                        dueAt,
                        endedAt,
                        returnStationId,
                        endReason,
                        lateNode.asBoolean(),
                        noChargeNode.isBoolean() && noChargeNode.asBoolean(),
                        corrNode.asBoolean()));
            }

            JsonNode pageNode = root.path("page");
            if (!pageNode.isObject()) {
                return FetchResult.failed();
            }
            JsonNode nextCursorNode = pageNode.path("nextCursor");
            String nextCursor;
            if (nextCursorNode.isMissingNode() || nextCursorNode.isNull()) {
                nextCursor = null;
            } else if (nextCursorNode.isString() && !nextCursorNode.asString().isBlank()) {
                nextCursor = nextCursorNode.asString();
            } else {
                log.warn("API-RNT-41 nextCursor 형식 오류 tenantId={} usage={} date={}", tenantId, usage, date);
                return FetchResult.failed();
            }
            int appliedSize = pageNode.path("size").isIntegralNumber()
                    ? pageNode.path("size").asInt()
                    : size;
            return FetchResult.ok(new DailyRentalsPage(
                    tenantId, totalCount, reconClosed, reconClosedDate, List.copyOf(items), nextCursor, appliedSize));
        } catch (RemoteCallException e) {
            log.warn(
                    "API-RNT-41 조회 실패 tenantId={} usage={} date={} status={} code={}",
                    tenantId,
                    usage,
                    date,
                    e.getStatus(),
                    e.getCode());
            Integer status = e.getStatus();
            return (status == null || status == HTTP_SERVICE_UNAVAILABLE)
                    ? FetchResult.unavailable()
                    : FetchResult.failed();
        } catch (HttpMessageConversionException | UnknownContentTypeException e) {
            log.warn(
                    "API-RNT-41 응답 파싱·콘텐츠 타입 오류 tenantId={} usage={} date={}: {}",
                    tenantId,
                    usage,
                    date,
                    e.getMessage());
            return FetchResult.failed();
        } catch (RestClientException e) {
            if (isResponseConversionError(e)) {
                log.warn("API-RNT-41 응답 변환 실패 tenantId={} usage={} date={}: {}", tenantId, usage, date, e.getMessage());
                return FetchResult.failed();
            }
            log.warn("API-RNT-41 무응답·통신 실패 tenantId={} usage={} date={}: {}", tenantId, usage, date, e.getMessage());
            return FetchResult.unavailable();
        }
    }

    private static boolean isResponseConversionError(Throwable throwable) {
        Throwable cursor = throwable;
        while (cursor != null) {
            if (cursor instanceof HttpMessageConversionException || cursor instanceof JacksonException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private static @Nullable String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }

    private static @Nullable String nullableText(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        return node.isString() && !node.asString().isBlank() ? node.asString() : null;
    }

    private static @Nullable LocalDate parseLocalDate(JsonNode node) {
        if (!node.isString() || node.asString().isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(node.asString());
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static @Nullable Instant parseInstant(JsonNode node) {
        if (!node.isString() || node.asString().isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(node.asString()).toInstant().truncatedTo(ChronoUnit.MICROS);
        } catch (DateTimeException e) {
            return null;
        }
    }

    private static @Nullable Instant parseOptionalInstant(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        return parseInstant(node);
    }
}
