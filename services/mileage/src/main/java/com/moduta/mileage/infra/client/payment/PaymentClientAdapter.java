package com.moduta.mileage.infra.client.payment;

import com.moduta.common.core.error.RemoteCallException;
import com.moduta.mileage.application.port.PaymentPort;
import com.moduta.mileage.infra.client.payment.PaymentClient.PaymentStatusQueryBody;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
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

/** F-MIL-08·11 payment 내부 API(API-PAY-09·13·14) 호출 어댑터. 무응답·503·형식 오류 시 empty를 반환한다. */
@Component
@RequiredArgsConstructor
class PaymentClientAdapter implements PaymentPort {

    private static final Logger log = LoggerFactory.getLogger(PaymentClientAdapter.class);

    private final PaymentClient client;

    @Override
    public Optional<List<PaymentStatusItem>> queryPaymentStatuses(List<String> paymentIds) {
        if (paymentIds.isEmpty()) {
            return Optional.of(List.of());
        }
        try {
            JsonNode root = client.queryPaymentStatuses(new PaymentStatusQueryBody(paymentIds));
            if (root == null || !root.path("data").isArray()) {
                log.warn("API-PAY-09 응답 data 배열이 비어 있습니다");
                return Optional.empty();
            }
            List<PaymentStatusItem> items = new ArrayList<>(root.path("data").size());
            for (JsonNode node : root.path("data")) {
                String paymentId = textOrNull(node, "paymentId");
                JsonNode foundNode = node.path("isFound");
                if (paymentId == null || !foundNode.isBoolean()) {
                    return Optional.empty();
                }
                boolean found = foundNode.asBoolean();
                String status = textOrNull(node, "status");
                Instant closedAt = parseOptionalInstant(node.path("closedAt"));
                if (node.has("closedAt") && !node.path("closedAt").isNull() && closedAt == null) {
                    return Optional.empty();
                }
                JsonNode seqNode = node.path("mileageLastSeq");
                Long lastSeq;
                if (seqNode.isMissingNode() || seqNode.isNull()) {
                    lastSeq = null;
                } else if (seqNode.isIntegralNumber()) {
                    lastSeq = seqNode.asLong();
                } else {
                    return Optional.empty();
                }
                items.add(new PaymentStatusItem(paymentId, found, status, closedAt, lastSeq));
            }
            return Optional.of(List.copyOf(items));
        } catch (RemoteCallException e) {
            log.warn("API-PAY-09 조회 실패 status={} code={}", e.getStatus(), e.getCode());
            return Optional.empty();
        } catch (RestClientException | HttpMessageConversionException e) {
            log.warn("API-PAY-09 통신 실패: {}", e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Optional<DailyRefundSummary> fetchDailyRefundSummary(String tenantId, LocalDate date) {
        try {
            JsonNode root = client.getDailyRefundSummary(tenantId, date.toString());
            if (root == null || !root.path("data").isObject()) {
                log.warn("API-PAY-13 응답 data가 비어 있습니다 tenantId={} date={}", tenantId, date);
                return Optional.empty();
            }
            JsonNode data = root.path("data");
            if (!tenantId.equals(textOrNull(data, "tenantId"))
                    || !date.toString().equals(textOrNull(data, "date"))) {
                return Optional.empty();
            }
            JsonNode countNode = data.path("refundCount");
            String totalText = textOrNull(data, "mileageRestoreAmountTotal");
            if (!countNode.isIntegralNumber() || totalText == null) {
                return Optional.empty();
            }
            int refundCount = countNode.asInt();
            long totalAmount;
            try {
                totalAmount = Long.parseLong(totalText);
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
            if (refundCount < 0 || totalAmount < 0L) {
                return Optional.empty();
            }
            return Optional.of(new DailyRefundSummary(tenantId, date, refundCount, totalAmount));
        } catch (RemoteCallException e) {
            log.warn(
                    "API-PAY-13 조회 실패 tenantId={} date={} status={} code={}",
                    tenantId,
                    date,
                    e.getStatus(),
                    e.getCode());
            return Optional.empty();
        } catch (RestClientException | HttpMessageConversionException e) {
            log.warn("API-PAY-13 통신 실패 tenantId={} date={}: {}", tenantId, date, e.getMessage());
            return Optional.empty();
        }
    }

    @Override
    public Optional<DailyRefundPage> fetchDailyRefunds(
            String tenantId, LocalDate date, @Nullable String cursor, int size) {
        try {
            JsonNode root = client.getDailyRefunds(tenantId, date.toString(), cursor, size);
            if (root == null || !root.path("data").isArray()) {
                log.warn("API-PAY-14 응답 data 배열이 비어 있습니다 tenantId={} date={}", tenantId, date);
                return Optional.empty();
            }
            List<DailyRefundItem> items = new ArrayList<>(root.path("data").size());
            for (JsonNode node : root.path("data")) {
                String refundReasonId = textOrNull(node, "refundReasonId");
                String paymentId = textOrNull(node, "paymentId");
                String userId = textOrNull(node, "userId");
                String itemTenantId = textOrNull(node, "tenantId");
                JsonNode amountNode = node.path("mileageRestoreAmount");
                Instant completedAt = parseOptionalInstant(node.path("completedAt"));
                if (refundReasonId == null
                        || paymentId == null
                        || userId == null
                        || itemTenantId == null
                        || !amountNode.isIntegralNumber()
                        || completedAt == null) {
                    return Optional.empty();
                }
                int restoreAmount = amountNode.asInt();
                if (restoreAmount < 0) {
                    return Optional.empty();
                }
                items.add(new DailyRefundItem(
                        refundReasonId, paymentId, userId, itemTenantId, restoreAmount, completedAt));
            }
            JsonNode pageNode = root.path("page");
            if (!pageNode.isObject()) {
                return Optional.empty();
            }
            JsonNode nextCursorNode = pageNode.path("nextCursor");
            String nextCursor;
            if (nextCursorNode.isMissingNode() || nextCursorNode.isNull()) {
                nextCursor = null;
            } else if (nextCursorNode.isString() && !nextCursorNode.asString().isBlank()) {
                nextCursor = nextCursorNode.asString();
            } else {
                return Optional.empty();
            }
            int appliedSize = pageNode.path("size").isIntegralNumber()
                    ? pageNode.path("size").asInt()
                    : size;
            return Optional.of(new DailyRefundPage(List.copyOf(items), nextCursor, appliedSize));
        } catch (RemoteCallException e) {
            log.warn(
                    "API-PAY-14 조회 실패 tenantId={} date={} status={} code={}",
                    tenantId,
                    date,
                    e.getStatus(),
                    e.getCode());
            return Optional.empty();
        } catch (RestClientException | HttpMessageConversionException e) {
            log.warn("API-PAY-14 통신 실패 tenantId={} date={}: {}", tenantId, date, e.getMessage());
            return Optional.empty();
        }
    }

    private static @Nullable String textOrNull(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() && !value.asString().isBlank() ? value.asString() : null;
    }

    private static @Nullable Instant parseOptionalInstant(JsonNode node) {
        if (!node.isString() || node.asString().isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(node.asString()).toInstant().truncatedTo(ChronoUnit.MICROS);
        } catch (DateTimeException e) {
            return null;
        }
    }
}
