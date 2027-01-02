package com.moduta.notification.application.intake;

import static com.moduta.notification.application.intake.Fields.require;

import java.time.OffsetDateTime;
import java.util.*;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.node.ObjectNode;

/** F-NTF-03 알림 저장 및 전송. API 5.3의 발신 이벤트와 저장할 문구 값. 물음표는 선택 또는 null 허용이다. */
enum PersonalAlert {
    RETURN_DONE("RNT-07", "반납 완료", "returnStationId endedAt feeAmount? lockReceivedAt?"),
    RETURN_DENIED("RNT-07", "반납 불가", "denyReason isSessionDiscarded"),
    LOCK_INCOMPLETE("RNT-07", "잠금 미완료", "bikeNo"),
    DUE_SOON("RNT-07", "반납 예정 15분 전", "dueAt"),
    OVERDUE_STARTED("RNT-07", "연체 시작", "dueAt theftConvertAt?"),
    THEFT_SOON("RNT-07", "도난 전환 30분 전", "theftConvertAt"),
    THEFT_CONVERTED("RNT-07", "도난 전환", "endedAt feeAmount? reportableUntil"),
    ADMIN_CHECKING("RNT-07", "대여 확인 중", "rentRequestId bikeNo"),
    LATE_CONFIRMED("RNT-07", "대여 확정", "bikeNo startedAt dueAt"),
    TENANT_STOPPED("RNT-07", "운영 중지·종료 지역 반납 안내", "tenantStatus appliedNo"),
    COMM_OUTAGE("RNT-07", "지자체 통신 장애", "startedAt lostBikeCount"),
    BIL_CHARGE_CORRECTED("BIL-03", "요금 정정", "rentalId beforeAmount afterAmount refundAmount"),
    BIL_DIFF_REFUND_COMPLETED("BIL-03", "차액 환불 완료", "rentalId refundAmount cardCancelAmount mileageRestoreAmount"),
    BIL_PAYMENT_SUCCEEDED("BIL-03", "결제 성공", "sourceType passId? paidArrearsCount?"),
    BIL_PAYMENT_FAILED("BIL-03", "결제 실패", "sourceType"),
    BIL_PASS_REFUND_COMPLETED("BIL-03", "이용권 환불 완료", "passId amount cardCancelAmount mileageRestoreAmount"),
    BIL_PASS_REFUND_FAILED("BIL-03", "이용권 환불 실패", "passId failReason"),
    BIL_TENANT_PAUSED("BIL-03", "이용권 사용 제한", "tenantName? passId"),
    BIL_TENANT_ENDED("BIL-03", "이용권 사용 종료", "tenantName? passId"),
    BIL_SUCCESSION_PASS_ISSUED("BIL-03", "승계 이용권 발급", "passId isPeriodRunning expiresAt?"),
    BIL_MANUAL_CHECK("BIL-03", "청구 확인 건 배정", "caseType"),
    BIL_DIFF_REFUND_UNCONFIRMED("BIL-03", "차액 환불 미확정", "caseType refundReasonId"),
    MIL_EARNED("MIL-02", "마일리지 적립", "rentalId tenantId rentPaid returnPaid totalPaid"),
    MIL_ALLOCATION_FAILED("MIL-02", "월 예산 배정 실패", "targetMonth fiscalYear"),
    MIL_BUDGET_EXHAUSTED("MIL-02", "월 예산 소진", "targetMonth tenantId remaining exhaustSeq"),
    RPT_NEW_REPORT("RPT-01", "새 신고 접수", "reportType subType? isRidingAtReport isLossInUse"),
    RPT_REPLY("RPT-02", "신고 답변", "changeKind replySeq reportType"),
    RPT_THEFT_HOLD_REALERT("RPT-03", "도난 보류 신고 재확인", "receivedAt realertScope"),
    RPT_REPORT_CLOSED("RPT-04", "신고 처리 결과", "closeReason channel reportType bikeNo"),
    FOP_MANUAL_REASSIGNED(
            "FOP-03", "작업 배정 변경", "taskId assignSeq changeType cause planVersion oldStationId? newStationId?"),
    FOP_DESTINATION_CHANGED(
            "FOP-03", "목적지 변경", "taskId assignSeq changeType cause planVersion oldStationId? newStationId?"),
    FOP_URGENT_RECOVERY_ASSIGNED(
            "FOP-03", "긴급 회수 배정", "taskId assignSeq changeType cause planVersion bikeNo? newStationId?"),
    FOP_QUANTITY_CHANGED("FOP-03", "권장 수량 변경", "taskId assignSeq changeType cause planVersion oldQty newQty"),
    FOP_BIKE_NOT_FOUND("FOP-03", "회수 대상 자전거 미발견", "notFoundId bikeNo visitId driverId reportId?"),
    ITG_SOURCE_CORRECTION("ITG-01", "원본 정정 필요", "errorClass"),
    STN_BEACON_INSPECTION_RECEIVED("STN-02", "비콘 점검 접수", "stationId hadOpenInspection"),
    TNT_ACTIVATION_SUBMITTED("TNT-04", "운영 요청 제출", "tenantId tenantName requestType"),
    TNT_ACTIVATION_ACCEPTED("TNT-04", "운영 요청 수락", "tenantId tenantName requestType"),
    TNT_ACTIVATION_REJECTED("TNT-04", "운영 요청 반려", "tenantId tenantName requestType rejectReason?"),
    TNT_MASTER_ISSUABLE("TNT-05", "지자체 MASTER 발급 가능", "tenantId tenantName jobId"),
    ACC_DRIVER_STOP_REJECTED_LATE("ACC-09", "기사 계정 중지 거절", "driverId rejectReason loadCount?"),
    ACCOUNT_SECURITY("ACC-11", "계정 보안 변경", "action");

    private static final java.util.regex.Pattern EXCEPTION_ID =
            java.util.regex.Pattern.compile("(?i)[0-9a-f]{8}-[0-9a-f]{4}-7[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    private final String code;
    final String title;
    private final String fields;

    PersonalAlert(String code, String title, String fields) {
        this.code = "EV-" + code;
        this.title = title;
        this.fields = fields;
    }

    static PersonalAlert resolve(String code, String kind) {
        return Arrays.stream(values())
                .filter(k -> k.code.equals(code) && k.name().equals(kind))
                .findFirst()
                .orElseThrow(() -> new com.moduta.common.event.consume.UnreadableEventException("발신 이벤트와 알림 종류 불일치"));
    }

    String priority() {
        return switch (this) {
            case RETURN_DONE, RETURN_DENIED, LOCK_INCOMPLETE, LATE_CONFIRMED, FOP_URGENT_RECOVERY_ASSIGNED -> "URGENT";
            case TENANT_STOPPED, BIL_TENANT_PAUSED, BIL_TENANT_ENDED -> "BULK";
            default -> "NORMAL";
        };
    }

    boolean operator() {
        return this == BIL_MANUAL_CHECK || this == BIL_DIFF_REFUND_UNCONFIRMED;
    }

    boolean fieldChange() {
        return code.equals("EV-FOP-03") && this != FOP_BIKE_NOT_FOUND;
    }

    static final Set<String> LOCAL = Set.of("TENANT_MASTER", "TENANT_GENERAL");
    static final Set<String> CENTRAL = Set.of("CENTRAL_MASTER");

    // 수신 역할을 보충하거나 중앙으로 바꾸지 않는다. 빈 역할 집합은 본인 앱이다.
    Set<String> recipients(Fields p, Fields params, @Nullable String tenant) {
        if (this == ACCOUNT_SECURITY || this == MIL_ALLOCATION_FAILED) require(tenant == null, "tenantId");
        else if (!operator()) require(tenant != null, "tenantId");
        if (p.has("targetTenantId")) require(p.text("targetTenantId").equals(tenant), "targetTenantId");
        Set<String> expected = switch (this) {
            case COMM_OUTAGE, STN_BEACON_INSPECTION_RECEIVED, FOP_BIKE_NOT_FOUND -> LOCAL;
            case MIL_ALLOCATION_FAILED, MIL_BUDGET_EXHAUSTED, TNT_ACTIVATION_SUBMITTED, TNT_MASTER_ISSUABLE -> CENTRAL;
            case ITG_SOURCE_CORRECTION,
                    TNT_ACTIVATION_ACCEPTED,
                    TNT_ACTIVATION_REJECTED,
                    ACC_DRIVER_STOP_REJECTED_LATE -> Set.of("TENANT_MASTER");
            case RPT_NEW_REPORT -> p.roles().equals(CENTRAL) ? CENTRAL : LOCAL;
            case RPT_THEFT_HOLD_REALERT ->
                params.one("realertScope", "TENANT_AND_CENTRAL", "CENTRAL_ONLY").equals("CENTRAL_ONLY")
                        ? CENTRAL
                        : Set.of("TENANT_MASTER", "TENANT_GENERAL", "CENTRAL_MASTER");
            case BIL_MANUAL_CHECK, BIL_DIFF_REFUND_UNCONFIRMED -> Set.of("BILLING_OPERATOR");
            default -> Set.of();
        };
        if (expected.contains("TENANT_MASTER") || code.equals("EV-FOP-03") || code.startsWith("EV-RPT"))
            p.text("targetTenantId");
        if (code.equals("EV-BIL-03")) p.one("target", operator() ? "BILLING_OPERATOR" : "USER");
        else p.absent("target");
        if (!operator()) p.absent("assigneeId", "assigneeVersion", "assignAction", "assignSeq", "previousAssigneeId");
        if (expected.isEmpty()) {
            p.absent("targetRoles");
            p.id("targetUserId");
        } else {
            p.absent("targetUserId");
            require(p.roles().equals(expected), "targetRoles");
        }
        return new TreeSet<>(expected);
    }

    ObjectNode content(Fields p, Fields m, @Nullable String tenant, OffsetDateTime requested, OffsetDateTime until) {
        var result = ((ObjectNode) m.json()).objectNode();
        for (String token : fields.split(" ", -1)) {
            String key = token.replace("?", "");
            if (!m.has(key) && token.endsWith("?")) {
                if (m.json().has(key)) result.putNull(key);
                continue;
            }
            if (key.endsWith("At") || key.equals("reportableUntil")) m.time(key);
            else if (key.startsWith("is") || key.equals("hadOpenInspection")) m.flag(key);
            else if (key.endsWith("Amount")
                    || key.endsWith("Count")
                    || key.endsWith("Seq")
                    || key.endsWith("Qty")
                    || key.endsWith("Paid")
                    || Set.of("appliedNo", "amount", "planVersion", "fiscalYear")
                            .contains(key)) m.number(key);
            else m.text(key);
            result.set(key, m.json().path(key));
        }
        if (m.has("tenantId")) require(m.text("tenantId").equals(tenant), "params.tenantId");
        if (m.has("reportType")) m.one("reportType", "USAGE_RETURN", "BREAKDOWN", "LOSS", "INQUIRY");
        if (fieldChange()) {
            require(
                    m.id("taskId").equals(p.id("businessId"))
                            && m.number("assignSeq") > 0
                            && p.text("causeId").equals(m.id("taskId") + ":" + m.number("assignSeq")),
                    "taskId");
            m.one("cause", "AUTO", "ADMIN", "ADMIN_URGENT", "SKIP");
        }
        switch (this) {
            case ACCOUNT_SECURITY -> {
                require(
                        m.json().size() == 1
                                && sameDbTime(requested, p.time("occurredAt"))
                                && sameDbTime(until, requested.plusHours(24)),
                        "ACCOUNT_SECURITY");
                m.one(
                        "action",
                        "SOCIAL_LINKED",
                        "SOCIAL_UNLINKED",
                        "PHONE_CHANGED",
                        "PASSWORD_RESET",
                        "ACCOUNT_RECOVERED",
                        "RECOVERY_CODE_REISSUED",
                        "PHONE_DETACHED",
                        "MIGRATION_LINKED");
            }
            case RPT_REPLY -> {
                m.one("changeKind", "NEW", "EDIT");
                require(m.number("replySeq") > 0, "replySeq");
            }
            case RPT_REPORT_CLOSED -> {
                String reason = m.one(
                        "closeReason", "INTAKE_DONE", "LONG_UNRECOVERED", "BREAKDOWN_CLEARED", "UNREGISTERED_BIKE");
                m.one("channel", reason.equals("UNREGISTERED_BIKE") ? "INBOX_PUSH" : "INBOX");
            }
            case ACC_DRIVER_STOP_REJECTED_LATE -> {
                p.id("requesterId");
                if (m.one("rejectReason", "ON_DUTY", "LOADED", "OTHER_LOCK").equals("LOADED")) m.number("loadCount");
            }
            case STN_BEACON_INSPECTION_RECEIVED -> {
                p.one("targetPermission", "F-STN-04");
                require(
                        until.isEqual(p.time("occurredAt").plusHours(24))
                                && p.text("businessId").equals(p.text("causeId")),
                        "inspection");
            }
            case ITG_SOURCE_CORRECTION ->
                require(
                        EXCEPTION_ID.matcher(p.text("businessId")).matches()
                                && EXCEPTION_ID.matcher(p.text("causeId")).matches()
                                && m.text("errorClass").matches("ITG_[A-Z]+(?:_[A-Z]+)*")
                                && !m.text("errorClass").equals("ITG_CHECK_MISMATCH")
                                && sameDbTime(until, requested.plusHours(24)),
                        "correction");
            case TNT_MASTER_ISSUABLE, TNT_ACTIVATION_ACCEPTED, TNT_ACTIVATION_REJECTED, TNT_ACTIVATION_SUBMITTED ->
                require(sameDbTime(until, requested.plusHours(24)), "validUntil");
            case FOP_MANUAL_REASSIGNED -> m.one("changeType", "ASSIGN", "RELEASE");
            case FOP_DESTINATION_CHANGED -> m.one("changeType", "DESTINATION");
            case FOP_QUANTITY_CHANGED -> m.one("changeType", "QUANTITY");
            case FOP_URGENT_RECOVERY_ASSIGNED -> {
                m.one("changeType", "ASSIGN");
                require(until.isEqual(p.time("occurredAt").plusMinutes(10)), "validUntil");
            }
            case MIL_EARNED ->
                require(
                        m.number("totalPaid") > 0
                                && m.number("totalPaid") == m.number("rentPaid") + m.number("returnPaid"),
                        "totalPaid");
            case BIL_PAYMENT_SUCCEEDED -> {
                if (m.one("sourceType", "PASS_PURCHASE", "ARREARS_PAYMENT").equals("PASS_PURCHASE")) m.text("passId");
                else m.number("paidArrearsCount");
            }
            case BIL_PAYMENT_FAILED -> m.one("sourceType", "PASS_PURCHASE", "ARREARS_PAYMENT");
            case BIL_SUCCESSION_PASS_ISSUED -> {
                if (m.flag("isPeriodRunning")) m.time("expiresAt");
            }
            case DUE_SOON, LATE_CONFIRMED -> require(until.isEqual(m.time("dueAt")), "dueAt");
            case THEFT_SOON -> require(until.isEqual(m.time("theftConvertAt")), "theftConvertAt");
            case TENANT_STOPPED -> m.one("tenantStatus", "PAUSED", "ENDED");
            case RETURN_DENIED ->
                m.one("denyReason", "STATION_CLOSED", "NO_BEACON", "OTHER_TENANT", "BEACON_UNKNOWN", "GPS_TOO_FAR");
            default -> {}
        }
        return result;
    }

    // 아웃박스 봉투는 PostgreSQL에 마이크로초로 저장되며 payload 시각은 나노초가 남을 수 있다.
    private static boolean sameDbTime(OffsetDateTime left, OffsetDateTime right) {
        return left.plusNanos(500)
                .truncatedTo(java.time.temporal.ChronoUnit.MICROS)
                .isEqual(right.plusNanos(500).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
    }

    boolean additional(Fields m, String target, boolean proposed) {
        return switch (this) {
            case ACCOUNT_SECURITY ->
                !Set.of("PHONE_DETACHED", "MIGRATION_LINKED").contains(m.text("action"));
            case RPT_REPLY -> m.text("changeKind").equals("NEW");
            case RPT_REPORT_CLOSED -> m.text("channel").equals("INBOX_PUSH");
            case RPT_NEW_REPORT ->
                switch (m.text("reportType")) {
                    case "LOSS" -> m.flag("isLossInUse");
                    case "USAGE_RETURN" ->
                        m.flag("isRidingAtReport")
                                && m.has("subType")
                                && Set.of("UNLOCK_FAIL", "RETURN_ISSUE").contains(m.text("subType"));
                    default -> false;
                };
            case RPT_THEFT_HOLD_REALERT ->
                proposed && (!CENTRAL.contains(target) || m.text("realertScope").equals("CENTRAL_ONLY"));
            case ACC_DRIVER_STOP_REJECTED_LATE -> proposed;
            case STN_BEACON_INSPECTION_RECEIVED -> !m.flag("hadOpenInspection");
            case BIL_SUCCESSION_PASS_ISSUED -> m.flag("isPeriodRunning");
            case RETURN_DONE,
                    RETURN_DENIED,
                    LOCK_INCOMPLETE,
                    LATE_CONFIRMED,
                    DUE_SOON,
                    OVERDUE_STARTED,
                    THEFT_SOON,
                    THEFT_CONVERTED,
                    TENANT_STOPPED,
                    COMM_OUTAGE,
                    BIL_CHARGE_CORRECTED,
                    BIL_PAYMENT_SUCCEEDED,
                    BIL_PAYMENT_FAILED,
                    BIL_PASS_REFUND_FAILED,
                    BIL_TENANT_PAUSED,
                    BIL_TENANT_ENDED,
                    BIL_MANUAL_CHECK,
                    BIL_DIFF_REFUND_UNCONFIRMED,
                    FOP_MANUAL_REASSIGNED,
                    FOP_DESTINATION_CHANGED,
                    FOP_URGENT_RECOVERY_ASSIGNED -> true;
            default -> false;
        };
    }
}
