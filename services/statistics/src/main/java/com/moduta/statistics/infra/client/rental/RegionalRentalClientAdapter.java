package com.moduta.statistics.infra.client.rental;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.statistics.application.port.RegionalRentalPort;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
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
 * F-STT-04 지역 rental 내부 API(API-RNT-40·41·42) 호출 어댑터.
 *
 * <p>연결 실패·타임아웃·503은 {@link FetchStatus#UNAVAILABLE}로, 4xx·기타 5xx·응답 형식 오류는
 * {@link FetchStatus#FAILED}로 구분해 반환한다.
 */
@Component
@RequiredArgsConstructor
class RegionalRentalClientAdapter implements RegionalRentalPort {

    private static final Logger log = LoggerFactory.getLogger(RegionalRentalClientAdapter.class);
    private static final int HTTP_SERVICE_UNAVAILABLE = 503;

    private final RegionalRentalClient client;

    @Override
    public FetchResult<DailyRentalCountsPage> fetchDailyRentalCounts(String tenantId, LocalDate from, LocalDate to) {
        try {
            JsonNode root = client.getDailyRentalCounts(tenantId, from.toString(), to.toString());
            if (root == null || !root.path("data").isObject()) {
                return FetchResult.failed();
            }
            JsonNode data = root.path("data");
            if (!tenantId.equals(textOrNull(data, "tenantId"))) {
                return FetchResult.failed();
            }
            ReconClosure closure = parseReconClosure(data);
            if (closure == null) {
                return FetchResult.failed();
            }
            JsonNode itemsNode = data.path("items");
            if (!itemsNode.isArray()) {
                return FetchResult.failed();
            }
            Map<LocalDate, Integer> counts = new LinkedHashMap<>();
            for (JsonNode item : itemsNode) {
                if (!item.isObject()) {
                    return FetchResult.failed();
                }
                LocalDate date = parseLocalDate(item.path("date"));
                JsonNode endedCountNode = item.path("endedCount");
                if (date == null || !endedCountNode.isIntegralNumber() || endedCountNode.asInt() < 0) {
                    return FetchResult.failed();
                }
                counts.put(date, endedCountNode.asInt());
            }
            return FetchResult.ok(
                    new DailyRentalCountsPage(tenantId, Map.copyOf(counts), closure.closed(), closure.closedDate()));
        } catch (RemoteCallException e) {
            log.warn(
                    "API-RNT-40 조회 실패 tenantId={} from={} to={} status={} code={}",
                    tenantId,
                    from,
                    to,
                    e.getStatus(),
                    e.getCode());
            return classifyRemoteError(e);
        } catch (HttpMessageConversionException | UnknownContentTypeException e) {
            log.warn("API-RNT-40 응답 파싱 오류 tenantId={} from={} to={}: {}", tenantId, from, to, e.getMessage());
            return FetchResult.failed();
        } catch (RestClientException e) {
            return classifyRestClientError("API-RNT-40", tenantId, e);
        }
    }

    @Override
    public FetchResult<DailyRentalsPage> fetchDailyRentals(
            String tenantId, String usage, LocalDate date, @Nullable String cursor, int size) {
        try {
            JsonNode root = client.getDailyRentals(tenantId, usage, date.toString(), cursor, size);
            if (root == null
                    || !root.path("data").isObject()
                    || !root.path("page").isObject()) {
                return FetchResult.failed();
            }
            JsonNode data = root.path("data");
            if (!tenantId.equals(textOrNull(data, "tenantId"))) {
                return FetchResult.failed();
            }
            JsonNode totalNode = data.path("totalCount");
            JsonNode itemsNode = data.path("items");
            ReconClosure closure = parseReconClosure(data);
            if (!totalNode.isIntegralNumber() || totalNode.asInt() < 0 || !itemsNode.isArray() || closure == null) {
                return FetchResult.failed();
            }

            String expectedPrefix = tenantId + "-";
            List<DailyRentalItem> items = new ArrayList<>(itemsNode.size());
            for (JsonNode item : itemsNode) {
                if (!item.isObject()) {
                    return FetchResult.failed();
                }
                String rentalId = textOrNull(item, "rentalId");
                JsonNode userIdNode = item.path("userId");
                String userId;
                if (userIdNode.isNull()) {
                    // 탈퇴 확정 회원의 대여는 API-RNT-41 계약상 userId가 null로 온다(Rent D-RNT-222, D-STT-22).
                    userId = null;
                } else if (userIdNode.isString() && !userIdNode.asString().isBlank()) {
                    userId = userIdNode.asString();
                } else {
                    return FetchResult.failed();
                }
                Instant startedAt = parseInstant(item.path("startedAt"));
                JsonNode noChargeNode = item.path("isNoCharge");
                JsonNode corrNode = item.path("isCorrection");
                if (rentalId == null
                        || !rentalId.startsWith(expectedPrefix)
                        || rentalId.length() > 40
                        || startedAt == null
                        || !noChargeNode.isBoolean()
                        || !corrNode.isBoolean()) {
                    return FetchResult.failed();
                }
                items.add(new DailyRentalItem(
                        rentalId, userId, startedAt, noChargeNode.asBoolean(), corrNode.asBoolean()));
            }

            CursorResult cursorResult = parseNextCursor(root.path("page"));
            if (!cursorResult.valid()) {
                return FetchResult.failed();
            }
            return FetchResult.ok(new DailyRentalsPage(
                    tenantId,
                    totalNode.asInt(),
                    closure.closed(),
                    closure.closedDate(),
                    List.copyOf(items),
                    cursorResult.nextCursor()));
        } catch (RemoteCallException e) {
            log.warn(
                    "API-RNT-41 조회 실패 tenantId={} usage={} date={} status={} code={}",
                    tenantId,
                    usage,
                    date,
                    e.getStatus(),
                    e.getCode());
            return classifyRemoteError(e);
        } catch (HttpMessageConversionException | UnknownContentTypeException e) {
            log.warn("API-RNT-41 응답 파싱 오류 tenantId={} usage={} date={}: {}", tenantId, usage, date, e.getMessage());
            return FetchResult.failed();
        } catch (RestClientException e) {
            return classifyRestClientError("API-RNT-41", tenantId, e);
        }
    }

    @Override
    public FetchResult<UnusedFixesPage> fetchUnusedFixes(
            String tenantId, LocalDate date, @Nullable String cursor, int size) {
        try {
            JsonNode root = client.getUnusedFixes(tenantId, date.toString(), cursor, size);
            if (root == null
                    || !root.path("data").isObject()
                    || !root.path("page").isObject()) {
                return FetchResult.failed();
            }
            JsonNode data = root.path("data");
            if (!tenantId.equals(textOrNull(data, "tenantId"))) {
                return FetchResult.failed();
            }
            JsonNode totalNode = data.path("totalCount");
            JsonNode itemsNode = data.path("items");
            ReconClosure closure = parseReconClosure(data);
            if (!totalNode.isIntegralNumber() || totalNode.asInt() < 0 || !itemsNode.isArray() || closure == null) {
                return FetchResult.failed();
            }

            String expectedPrefix = tenantId + "-";
            List<UnusedFixItem> items = new ArrayList<>(itemsNode.size());
            for (JsonNode item : itemsNode) {
                if (!item.isObject()) {
                    return FetchResult.failed();
                }
                String rentalId = textOrNull(item, "rentalId");
                LocalDate originalStartDate = parseLocalDate(item.path("originalStartDate"));
                if (rentalId == null
                        || !rentalId.startsWith(expectedPrefix)
                        || rentalId.length() > 40
                        || originalStartDate == null) {
                    return FetchResult.failed();
                }
                items.add(new UnusedFixItem(rentalId, originalStartDate));
            }

            CursorResult cursorResult = parseNextCursor(root.path("page"));
            if (!cursorResult.valid()) {
                return FetchResult.failed();
            }
            return FetchResult.ok(new UnusedFixesPage(
                    tenantId,
                    totalNode.asInt(),
                    closure.closed(),
                    closure.closedDate(),
                    List.copyOf(items),
                    cursorResult.nextCursor()));
        } catch (RemoteCallException e) {
            log.warn(
                    "API-RNT-42 조회 실패 tenantId={} date={} status={} code={}",
                    tenantId,
                    date,
                    e.getStatus(),
                    e.getCode());
            return classifyRemoteError(e);
        } catch (HttpMessageConversionException | UnknownContentTypeException e) {
            log.warn("API-RNT-42 응답 파싱 오류 tenantId={} date={}: {}", tenantId, date, e.getMessage());
            return FetchResult.failed();
        } catch (RestClientException e) {
            return classifyRestClientError("API-RNT-42", tenantId, e);
        }
    }

    private static <T> FetchResult<T> classifyRemoteError(RemoteCallException e) {
        Integer status = e.getStatus();
        return (status == null || status == HTTP_SERVICE_UNAVAILABLE)
                ? FetchResult.unavailable()
                : FetchResult.failed();
    }

    private static <T> FetchResult<T> classifyRestClientError(String apiName, String tenantId, RestClientException e) {
        if (isResponseConversionError(e)) {
            log.warn("{} 응답 변환 실패 tenantId={}: {}", apiName, tenantId, e.getMessage());
            return FetchResult.failed();
        }
        log.warn("{} 무응답·통신 실패 tenantId={}: {}", apiName, tenantId, e.getMessage());
        return FetchResult.unavailable();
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

    private static @Nullable ReconClosure parseReconClosure(JsonNode data) {
        JsonNode closedNode = data.path("isReconClosed");
        if (!closedNode.isBoolean()) {
            return null;
        }
        boolean closed = closedNode.asBoolean();
        JsonNode dateNode = data.path("reconClosedDate");
        LocalDate closedDate;
        if (dateNode.isMissingNode() || dateNode.isNull()) {
            closedDate = null;
        } else {
            closedDate = parseLocalDate(dateNode);
            if (closedDate == null) {
                return null;
            }
        }
        if (closed && closedDate == null) {
            return null;
        }
        return new ReconClosure(closed, closedDate);
    }

    private static CursorResult parseNextCursor(JsonNode pageNode) {
        JsonNode nextCursorNode = pageNode.path("nextCursor");
        if (nextCursorNode.isMissingNode() || nextCursorNode.isNull()) {
            return new CursorResult(true, null);
        }
        if (nextCursorNode.isString() && !nextCursorNode.asString().isBlank()) {
            return new CursorResult(true, nextCursorNode.asString());
        }
        return new CursorResult(false, null);
    }

    private static @Nullable String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString() : null;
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

    private record ReconClosure(boolean closed, @Nullable LocalDate closedDate) {}

    private record CursorResult(boolean valid, @Nullable String nextCursor) {}
}
