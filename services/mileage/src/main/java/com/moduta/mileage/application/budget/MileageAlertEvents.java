package com.moduta.mileage.application.budget;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.event.EventType;
import com.moduta.common.event.outbox.Outbox;
import com.moduta.common.event.outbox.OutboxEvent;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/** F-MIL-02·06·10 적립·예산 알림(EV-MIL-02) 및 운영 경보(EV-COM-01) 아웃박스 발행 도우미. */
public final class MileageAlertEvents {

    static final String TOPIC_ALERT = "alert-requested";
    static final String TOPIC_OPS_ALERT = "ops-alert-requested";

    private static final ZoneOffset KST = ZoneOffset.ofHours(9);
    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final Duration OPS_VALID_DURATION = Duration.ofHours(24);

    private static final EventType<EarnedAlertPayload> EV_MIL_02_EARNED =
            new EventType<>("EV-MIL-02", 1, EarnedAlertPayload.class);
    private static final EventType<BudgetAlertPayload> EV_MIL_02 =
            new EventType<>("EV-MIL-02", 1, BudgetAlertPayload.class);
    private static final EventType<OpsAlertPayload> EV_COM_01 = new EventType<>("EV-COM-01", 1, OpsAlertPayload.class);

    private MileageAlertEvents() {}

    /** F-MIL-10 E1 총예산 미등록 배정 실패 알림(EV-MIL-02 MIL_ALLOCATION_FAILED). */
    static void publishAllocationFailed(Outbox outbox, LocalDate targetMonth, Instant occurredAt) {
        String monthText = MONTH_FMT.format(targetMonth);
        String causeId = "ALLOCATION_FAILED:" + monthText;
        OffsetDateTime occurredKst = occurredAt.atOffset(KST);
        OffsetDateTime validUntil = nextMonthStartKst(targetMonth);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("targetMonth", monthText);
        params.put("fiscalYear", targetMonth.getYear());

        BudgetAlertPayload payload = new BudgetAlertPayload(
                "MIL_ALLOCATION_FAILED",
                "NORMAL",
                List.of("CENTRAL_MASTER"),
                null,
                occurredKst,
                validUntil,
                causeId,
                causeId,
                params);
        outbox.add(OutboxEvent.of(EV_MIL_02, TOPIC_ALERT, causeId, payload).withOccurredAt(occurredAt));
    }

    /** F-MIL-10 E1 회계연도 총예산 없음 운영 경보(EV-COM-01 MIL_NO_ANNUAL_BUDGET). */
    static void publishNoAnnualBudgetOpsAlert(Outbox outbox, LocalDate targetMonth, Instant occurredAt) {
        String monthText = MONTH_FMT.format(targetMonth);
        String causeId = "NO_ANNUAL_BUDGET:" + monthText;
        OffsetDateTime occurredKst = occurredAt.atOffset(KST);
        OffsetDateTime validUntil = occurredAt.plus(OPS_VALID_DURATION).atOffset(KST);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("targetMonth", monthText);

        OpsAlertPayload payload = new OpsAlertPayload(
                "MIL_NO_ANNUAL_BUDGET", "ROOT", "URGENT", occurredKst, validUntil, causeId, causeId, params);
        outbox.add(OutboxEvent.of(EV_COM_01, TOPIC_OPS_ALERT, causeId, payload).withOccurredAt(occurredAt));
    }

    /** F-MIL-11 E2 환불 복구 대조 불일치 운영 경보(EV-COM-01 MIL_REFUND_MISMATCH). */
    public static void publishRefundMismatch(
            Outbox outbox,
            String tenantId,
            LocalDate targetDate,
            int paymentCount,
            long paymentSum,
            int localCount,
            long localSum,
            Instant occurredAt) {
        String dateText = targetDate.toString();
        String causeId = "REFUND_MISMATCH:" + tenantId + ":" + dateText;
        OffsetDateTime occurredKst = occurredAt.atOffset(KST);
        OffsetDateTime validUntil = occurredAt.plus(OPS_VALID_DURATION).atOffset(KST);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("tenantId", tenantId);
        params.put("targetDate", dateText);
        params.put("paymentCount", paymentCount);
        params.put("paymentSum", Long.toString(paymentSum));
        params.put("localCount", localCount);
        params.put("localSum", Long.toString(localSum));

        OpsAlertPayload payload = new OpsAlertPayload(
                "MIL_REFUND_MISMATCH", "ROOT", "URGENT", occurredKst, validUntil, causeId, causeId, params);
        outbox.add(OutboxEvent.of(EV_COM_01, TOPIC_OPS_ALERT, causeId, payload)
                .withTenant(new TenantId(tenantId))
                .withOccurredAt(occurredAt));
    }

    /** F-MIL-11 E1 환불 복구 대조 1시간 지연 운영 경보(EV-COM-01 MIL_REFUND_RECONCILE_DELAYED, D-MIL-48). */
    public static void publishRefundReconcileDelayed(
            Outbox outbox, String tenantId, LocalDate targetDate, long delayedMinutes, Instant occurredAt) {
        String dateText = targetDate.toString();
        String causeId = "REFUND_RECONCILE_DELAYED:" + tenantId + ":" + dateText;
        OffsetDateTime occurredKst = occurredAt.atOffset(KST);
        OffsetDateTime validUntil = occurredAt.plus(OPS_VALID_DURATION).atOffset(KST);

        Map<String, @Nullable Object> params = new LinkedHashMap<>();
        params.put("tenantId", tenantId);
        params.put("targetDate", dateText);
        params.put("delayedMinutes", delayedMinutes);

        OpsAlertPayload payload = new OpsAlertPayload(
                "MIL_REFUND_RECONCILE_DELAYED", "ROOT", "URGENT", occurredKst, validUntil, causeId, causeId, params);
        outbox.add(OutboxEvent.of(EV_COM_01, TOPIC_OPS_ALERT, causeId, payload)
                .withTenant(new TenantId(tenantId))
                .withOccurredAt(occurredAt));
    }

    /** F-MIL-12 E2 운영 종료 지자체 7일 연속 무응답 제외 운영 경보(EV-COM-01 MIL_EARN_RECONCILE_EXCLUDED). */
    public static void publishEarnReconcileExcluded(
            Outbox outbox, String tenantId, int noResponseDays, @Nullable LocalDate lastDoneDate, Instant occurredAt) {
        String causeId = "EARN_RECONCILE_EXCLUDED:" + tenantId;
        OffsetDateTime occurredKst = occurredAt.atOffset(KST);
        OffsetDateTime validUntil = occurredAt.plus(OPS_VALID_DURATION).atOffset(KST);

        Map<String, @Nullable Object> params = new LinkedHashMap<>();
        params.put("tenantId", tenantId);
        params.put("noResponseDays", noResponseDays);
        params.put("lastDoneDate", lastDoneDate == null ? null : lastDoneDate.toString());

        OpsAlertPayload payload = new OpsAlertPayload(
                "MIL_EARN_RECONCILE_EXCLUDED", "ROOT", "URGENT", occurredKst, validUntil, causeId, causeId, params);
        outbox.add(OutboxEvent.of(EV_COM_01, TOPIC_OPS_ALERT, causeId, payload)
                .withTenant(new TenantId(tenantId))
                .withOccurredAt(occurredAt));
    }

    /** F-MIL-02 A2·F-MIL-06 E1·F-MIL-10 7단계 지자체 월 예산 소진 중단 알림(EV-MIL-02 MIL_BUDGET_EXHAUSTED). */
    public static void publishBudgetExhausted(
            Outbox outbox, String tenantId, LocalDate targetMonth, long remaining, int exhaustSeq, Instant occurredAt) {
        String monthText = MONTH_FMT.format(targetMonth);
        String causeId = monthText + ":" + tenantId + ":" + exhaustSeq;
        OffsetDateTime occurredKst = occurredAt.atOffset(KST);
        OffsetDateTime validUntil = nextMonthStartKst(targetMonth);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("tenantId", tenantId);
        params.put("targetMonth", monthText);
        params.put("remaining", Long.toString(remaining));
        params.put("exhaustSeq", exhaustSeq);

        BudgetAlertPayload payload = new BudgetAlertPayload(
                "MIL_BUDGET_EXHAUSTED",
                "NORMAL",
                List.of("CENTRAL_MASTER"),
                null,
                occurredKst,
                validUntil,
                causeId,
                causeId,
                params);
        outbox.add(OutboxEvent.of(EV_MIL_02, TOPIC_ALERT, causeId, payload)
                .withTenant(new TenantId(tenantId))
                .withOccurredAt(occurredAt));
    }

    /** F-MIL-06 6단계 대여 번호별 최초 1P 이상 적립 확정 알림(EV-MIL-02 MIL_EARNED). */
    public static void publishEarned(
            Outbox outbox,
            String userId,
            String tenantId,
            String rentalId,
            int rentPaid,
            int returnPaid,
            Instant occurredAt) {
        int totalPaid = rentPaid + returnPaid;
        OffsetDateTime occurredKst = occurredAt.atOffset(KST);
        OffsetDateTime validUntil = occurredAt.plus(OPS_VALID_DURATION).atOffset(KST);

        Map<String, Object> params = new LinkedHashMap<>();
        params.put("rentalId", rentalId);
        params.put("tenantId", tenantId);
        params.put("rentPaid", rentPaid);
        params.put("returnPaid", returnPaid);
        params.put("totalPaid", totalPaid);

        EarnedAlertPayload payload = new EarnedAlertPayload(
                "MIL_EARNED", "NORMAL", userId, occurredKst, validUntil, rentalId, rentalId, params);
        outbox.add(OutboxEvent.of(EV_MIL_02_EARNED, TOPIC_ALERT, userId, payload)
                .withTenant(new TenantId(tenantId))
                .withOccurredAt(occurredAt));
    }

    private static OffsetDateTime nextMonthStartKst(LocalDate targetMonth) {
        return targetMonth.plusMonths(1).atStartOfDay().atOffset(KST);
    }

    record EarnedAlertPayload(
            String alertType,
            String priority,
            String targetUserId,
            OffsetDateTime occurredAt,
            OffsetDateTime validUntil,
            String causeId,
            String businessId,
            Map<String, Object> params) {}

    record BudgetAlertPayload(
            String alertType,
            String priority,
            List<String> targetRoles,
            @Nullable String targetTenantId,
            OffsetDateTime occurredAt,
            OffsetDateTime validUntil,
            String causeId,
            String businessId,
            Map<String, Object> params) {}

    record OpsAlertPayload(
            String alertType,
            String target,
            String priority,
            OffsetDateTime occurredAt,
            OffsetDateTime validUntil,
            String causeId,
            String businessId,
            Map<String, @Nullable Object> params) {}
}
