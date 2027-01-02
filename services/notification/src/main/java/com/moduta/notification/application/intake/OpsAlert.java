package com.moduta.notification.application.intake;

import static com.moduta.notification.application.intake.Fields.require;

import java.util.*;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** F-NTF-03 알림 저장 및 전송. EV-COM-01은 여러 발행자가 같은 번호를 사용한다. */
public final class OpsAlert {
    private OpsAlert() {}

    private static final Map<String, Set<String>> KINDS = Map.ofEntries(
            Map.entry(
                    "RENTAL",
                    Set.of(
                            "RNT_COMM_OUTAGE",
                            "RNT_BIKE_APPLY_DELAY",
                            "RNT_COPY_SYNC_FAILED",
                            "RNT_COPY_DIFF_LARGE",
                            "RNT_FEE_APPLY_DELAY")),
            Map.entry(
                    "BILLING",
                    Set.of(
                            "BIL_CORRECTION_REJECTED",
                            "BIL_CHARGE_CONFLICT",
                            "BIL_PAYMENT_RESULT_MISMATCH",
                            "BIL_REFUND_RESULT_MISMATCH",
                            "BIL_WITHDRAWAL_CONFLICT",
                            "BIL_CHECK_OVERDUE",
                            "BIL_USAGE_MARK_STALE")),
            Map.entry(
                    "PAYMENT",
                    Set.of(
                            "PAY_PAYMENT_UNRESOLVED",
                            "PAY_REFUND_UNRESOLVED",
                            "PAY_ABNORMAL_CANCEL_UNRESOLVED",
                            "PAY_ABNORMAL_CANCELED",
                            "PAY_ABNORMAL_CANCEL_REJECTED")),
            Map.entry("SETTLEMENT", Set.of("SET_UNCLOSED_OVERDUE", "SET_ANOMALY_ISOLATED")),
            Map.entry(
                    "MILEAGE",
                    Set.of(
                            "MIL_NO_ANNUAL_BUDGET",
                            "MIL_REFUND_RECONCILE_DELAYED",
                            "MIL_REFUND_MISMATCH",
                            "MIL_EARN_RECONCILE_EXCLUDED")),
            Map.entry(
                    "PREDICTION",
                    Set.of(
                            "PRD_REFRESH_STOPPED",
                            "PRD_REFRESH_RECOVERED",
                            "PRD_FIRST_REFRESH_FAILED",
                            "PRD_EXPORT_FAILED")),
            Map.entry("BIKE", Set.of("BIK_REPAIR_DELAY", "BIK_INVALID_RELEASE", "BIK_UNKNOWN_BIKE", "BIK_BAD_INTAKE")),
            Map.entry("INTEGRATION", Set.of("ITG_ASSET_STALLED", "ITG_RETRY_EXHAUSTED", "ITG_ASSET_UNRESOLVED")),
            Map.entry(
                    "ACCOUNT",
                    Set.of("ACC_DRIVER_STOP_UNRESOLVED", "ACC_WITHDRAWAL_UNRESOLVED", "ACC_TENANT_FOLLOWUP_FAILED")),
            Map.entry(
                    "TENANT",
                    Set.of(
                            "TNT_UNKNOWN_TENANT_EVENT",
                            "TNT_NUMBER_SHORTAGE",
                            "TNT_COPY_ACK_MISSING",
                            "TNT_NAME_CONFLICT_REPEATED")),
            Map.entry(
                    "POLICY", Set.of("POL_NOTICE_UNCONFIRMED", "POL_TERMINATION_STALLED", "POL_RECOVERY_IMPOSSIBLE")));
    private static final Set<String> NORMAL =
            Set.of("PRD_REFRESH_RECOVERED", "PRD_EXPORT_FAILED", "SET_UNCLOSED_OVERDUE");

    static tools.jackson.databind.JsonNode content(
            String source, String kind, @Nullable String tenant, Fields p, Fields m) {
        require(KINDS.getOrDefault(source, Set.of()).contains(kind), "alertType");
        p.one("target", "ROOT");
        p.absent("targetUserId", "targetRoles", "assigneeId", "targetTenantId");
        p.one("priority", NORMAL.contains(kind) ? "NORMAL" : "URGENT");
        require(!m.json().isEmpty(), "params");
        m.absent("userId", "phone", "phoneNumber", "name", "birthDate", "email", "token", "password");
        if (Set.of("BIKE", "PREDICTION", "RENTAL").contains(source) || m.has("tenantId"))
            require(m.text("tenantId").equals(tenant), "params.tenantId");
        if (source.equals("PAYMENT")) {
            m.id("paymentId");
            m.number("amount");
            if (kind.equals("PAY_REFUND_UNRESOLVED")) m.id("refundId");
        }
        if (source.equals("BILLING")) m.absent("amount", "paymentAmount", "refundAmount", "memberId");
        switch (kind) {
            case "BIL_CHARGE_CONFLICT", "BIL_CORRECTION_REJECTED" -> {
                require(m.id("rentalId").equals(p.text("businessId")), "rentalId");
                m.number("revision");
                if (kind.equals("BIL_CORRECTION_REJECTED")) m.text("rejectReason");
            }
            case "BIL_PAYMENT_RESULT_MISMATCH", "BIL_REFUND_RESULT_MISMATCH" -> {
                m.text("caseType");
                m.text("targetType");
            }
            case "BIL_CHECK_OVERDUE" -> {
                m.text("targetType");
                m.number("checkCount");
            }
            case "BIL_WITHDRAWAL_CONFLICT" -> {
                require(m.json().has("lockedWithdrawalRequestId"), "lockedWithdrawalRequestId");
                if (m.has("lockedWithdrawalRequestId")) m.id("lockedWithdrawalRequestId");
            }
            case "BIL_USAGE_MARK_STALE" -> {
                m.number("usageCount");
                var tenants = m.json().path("tenantIds");
                require(tenants.isArray() && !tenants.isEmpty(), "tenantIds");
                for (var id : tenants) require(id.isString() && id.asString().matches("(?!000)[0-9]{3}"), "tenantIds");
            }
            case "POL_NOTICE_UNCONFIRMED" -> {
                m.id("reservationId");
                m.number("changeNo");
            }
            case "POL_TERMINATION_STALLED", "POL_RECOVERY_IMPOSSIBLE" -> m.text("tenantId");
            case "PRD_EXPORT_FAILED" -> {
                m.text("exportType");
                m.text("targetDate");
            }
            case "TNT_NAME_CONFLICT_REPEATED", "SET_UNCLOSED_OVERDUE" -> {
                return rootParams(kind, tenant, p.text("businessId"), p.text("causeId"), m.json());
            }
            case "TNT_UNKNOWN_TENANT_EVENT" -> {
                m.text("tenantId");
                m.text("sourceEvent");
            }
            case "TNT_NUMBER_SHORTAGE" -> {
                m.text("issuedTenantId");
                m.number("remainingCount");
            }
            case "TNT_COPY_ACK_MISSING" -> {
                m.text("tenantId");
                m.number("changeNo");
                m.text("changeType");
                m.number("attemptCount");
            }
            case "ACC_DRIVER_STOP_UNRESOLVED" -> {
                m.text("tenantId");
                m.id("driverId");
                m.number("checkCount");
            }
            case "ACC_TENANT_FOLLOWUP_FAILED" -> {
                m.text("tenantId");
                m.number("changeNo");
                m.number("pendingCount");
            }
            case "ACC_WITHDRAWAL_UNRESOLVED" -> {
                m.text("rentalLock");
                m.text("billingLock");
                m.number("checkCount");
            }
            case "SET_ANOMALY_ISOLATED" -> {
                m.one("targetType", "COLLECTION", "REFUND");
                m.text("reason");
                m.one("source", "EVENT", "RECON");
            }
            case "MIL_NO_ANNUAL_BUDGET" -> m.text("targetMonth");
            case "MIL_REFUND_RECONCILE_DELAYED" -> {
                m.text("tenantId");
                m.text("targetDate");
                m.number("delayedMinutes");
            }
            case "MIL_REFUND_MISMATCH" -> {
                m.text("tenantId");
                m.text("targetDate");
                m.number("paymentCount");
                m.number("localCount");
                m.text("paymentSum");
                m.text("localSum");
            }
            case "MIL_EARN_RECONCILE_EXCLUDED" -> {
                m.text("tenantId");
                m.number("noResponseDays");
            }
            case "ITG_ASSET_STALLED", "ITG_RETRY_EXHAUSTED", "ITG_ASSET_UNRESOLVED" -> m.text("errorClass");
            case "RNT_COMM_OUTAGE" -> {
                m.time("startedAt");
                m.number("lostBikeCount");
            }
            case "RNT_BIKE_APPLY_DELAY" -> {
                m.text("bikeNo");
                m.text("reasonType");
                m.number("setSeq");
            }
            case "RNT_COPY_SYNC_FAILED" -> {
                m.text("target");
                m.time("failedSince");
            }
            case "RNT_COPY_DIFF_LARGE" -> {
                m.text("target");
                m.number("changedCount");
                m.number("totalCount");
            }
            case "RNT_FEE_APPLY_DELAY" -> {
                m.number("pendingCount");
                m.time("oldestConfirmedAt");
            }
            case "BIK_INVALID_RELEASE", "BIK_UNKNOWN_BIKE" -> {
                if (kind.equals("BIK_INVALID_RELEASE") || m.has("reasonType") || m.has("requestSeq")) {
                    m.text("reasonType");
                    require(m.number("requestSeq") > 0, "requestSeq");
                }
            }
            default -> {}
        }
        return project(source, m);
    }

    /** 이전 판에서 저장한 대기 건도 수신할 때와 같은 기준으로 검증한다. */
    public static JsonNode rootParams(
            String kind, @Nullable String tenant, String business, String cause, JsonNode params) {
        var m = new Fields(params);
        String id = m.text("tenantId");
        require(id.equals(tenant), "tenantId");
        var result = ((ObjectNode) params).objectNode().put("tenantId", id);
        if (kind.equals("TNT_NAME_CONFLICT_REPEATED")) {
            long change = m.number("infoChangeNo");
            require(change > 0, "infoChangeNo");
            require(id.equals(business), "businessId");
            require(cause.equals(id + ":" + change), "causeId");
            return result.set("infoChangeNo", params.path("infoChangeNo"));
        }
        require(kind.equals("SET_UNCLOSED_OVERDUE"), "alertType");
        String month = m.text("settlementMonth");
        require(month.matches("[0-9]{4}-(0[1-9]|1[0-2])"), "settlementMonth");
        require((id + ":" + month).equals(business), "businessId");
        require(cause.matches("(?i)[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}"), "causeId");
        String status = m.one("status", "OPEN", "HOLD");
        result.put("settlementMonth", month).put("status", status);
        if (status.equals("HOLD")) {
            result.put(
                    "holdReason", m.one("holdReason", "MISMATCH", "PENDING_REFUND", "NO_RESPONSE", "NO_TENANT_LIST"));
            m.time("holdStartedAt");
            result.set("holdStartedAt", params.path("holdStartedAt"));
        } else m.absent("holdReason", "holdStartedAt");
        return result;
    }

    // 새 필드가 추가되어도 운영 경보에 다른 대상의 식별 정보나 중첩 원문이 섞이지 않게 한다.
    private static tools.jackson.databind.JsonNode project(String source, Fields m) {
        String keys = switch (source) {
            case "BILLING" ->
                "rentalId revision rejectReason caseType targetType checkCount lockedWithdrawalRequestId usageCount tenantIds";
            case "TENANT" ->
                "tenantId infoChangeNo sourceEvent issuedTenantId remainingCount changeNo changeType effectiveAt attemptCount";
            case "ACCOUNT" -> "tenantId driverId checkCount rentalLock billingLock changeNo pendingCount";
            case "POLICY" -> "tenantId reservationId changeNo appliedNo";
            case "SETTLEMENT" -> "tenantId settlementMonth status holdReason holdStartedAt targetType reason source";
            case "PAYMENT" -> "paymentId refundId amount checkCount declineReason";
            case "MILEAGE" ->
                "tenantId targetMonth targetDate paymentCount paymentSum localCount localSum delayedMinutes noResponseDays lastDoneDate";
            case "RENTAL" ->
                "tenantId startedAt lostBikeCount bikeNo reasonType setSeq target failedSince changedCount totalCount pendingCount oldestConfirmedAt";
            case "BIKE" -> "tenantId reasonType requestSeq";
            case "PREDICTION" -> "tenantId exportType targetDate";
            case "INTEGRATION" -> "errorClass";
            default -> throw new IllegalStateException();
        };
        var result = ((tools.jackson.databind.node.ObjectNode) m.json()).objectNode();
        for (String key : keys.split(" ", -1)) {
            if (!m.json().has(key)) continue;
            var value = m.json().path(key);
            if (key.equals("tenantIds")) {
                if (!m.has("usageCount")) continue;
                require(value.isArray(), "tenantIds");
                for (var id : value) require(id.isString() && id.asString().matches("(?!000)[0-9]{3}"), "tenantIds");
            } else require(value.isValueNode(), key);
            result.set(key, value);
        }
        if (source.equals("PREDICTION") && m.has("apis")) {
            var apis = m.json().path("apis");
            require(apis.isArray() && apis.size() >= 1 && apis.size() <= 3, "apis");
            var out = result.putArray("apis");
            for (var item : apis) {
                var data = new Fields(item);
                var api = out.addObject().put("api", data.one("api", "FORECAST", "MILEAGE", "TRUCK"));
                for (String key : List.of("lastSuccessBaseAt", "firstFailedBaseAt", "reason")) {
                    if (data.has(key)) api.put(key, data.text(key));
                }
            }
        }
        return result;
    }
}
