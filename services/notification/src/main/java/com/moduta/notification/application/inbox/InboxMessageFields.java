package com.moduta.notification.application.inbox;

import java.util.List;

/** F-NTF-02 내 알림 확인. API-NTF-08은 5.2·5.3의 측정·전달·순서 판정 자료를 내보내지 않는다. */
final class InboxMessageFields {
    private InboxMessageFields() {}

    static List<String> forKind(String kind) {
        return switch (kind) {
            case "RETURN_DONE" -> List.of("returnStationId", "endedAt", "feeAmount");
            case "RETURN_DENIED" -> List.of("denyReason", "isSessionDiscarded");
            case "LOCK_INCOMPLETE" -> List.of("bikeNo");
            case "DUE_SOON" -> List.of("dueAt");
            case "OVERDUE_STARTED" -> List.of("dueAt", "theftConvertAt");
            case "THEFT_SOON" -> List.of("theftConvertAt");
            case "THEFT_CONVERTED" -> List.of("endedAt", "feeAmount", "reportableUntil");
            case "ADMIN_CHECKING" -> List.of("rentRequestId", "bikeNo");
            case "LATE_CONFIRMED" -> List.of("bikeNo", "startedAt", "dueAt");
            case "TENANT_STOPPED" -> List.of("tenantStatus", "appliedNo");
            case "COMM_OUTAGE" -> List.of("startedAt", "lostBikeCount");
            case "BIL_CHARGE_CORRECTED" -> List.of("rentalId", "beforeAmount", "afterAmount", "refundAmount");
            case "BIL_DIFF_REFUND_COMPLETED" ->
                List.of("rentalId", "refundAmount", "cardCancelAmount", "mileageRestoreAmount");
            case "BIL_PAYMENT_SUCCEEDED" -> List.of("sourceType", "passId", "paidArrearsCount");
            case "BIL_PAYMENT_FAILED" -> List.of("sourceType");
            case "BIL_PASS_REFUND_COMPLETED" -> List.of("passId", "amount", "cardCancelAmount", "mileageRestoreAmount");
            case "BIL_PASS_REFUND_FAILED" -> List.of("passId", "failReason");
            case "BIL_TENANT_PAUSED", "BIL_TENANT_ENDED" -> List.of("tenantName", "passId");
            case "BIL_SUCCESSION_PASS_ISSUED" -> List.of("passId", "isPeriodRunning", "expiresAt");
            case "BIL_MANUAL_CHECK" -> List.of("caseType");
            case "BIL_DIFF_REFUND_UNCONFIRMED" -> List.of("caseType", "refundReasonId");
            case "MIL_EARNED" -> List.of("rentalId", "tenantId", "rentPaid", "returnPaid", "totalPaid");
            case "MIL_ALLOCATION_FAILED" -> List.of("targetMonth", "fiscalYear");
            case "MIL_BUDGET_EXHAUSTED" -> List.of("targetMonth", "tenantId", "remaining", "exhaustSeq");
            case "RPT_NEW_REPORT" -> List.of("reportType", "subType", "isRidingAtReport", "isLossInUse");
            case "RPT_REPLY" -> List.of("changeKind", "reportType", "replySeq");
            case "RPT_THEFT_HOLD_REALERT" -> List.of("receivedAt", "realertScope");
            case "RPT_REPORT_CLOSED" -> List.of("closeReason", "reportType", "bikeNo");
            case "FOP_MANUAL_REASSIGNED",
                    "FOP_URGENT_RECOVERY_ASSIGNED",
                    "FOP_QUANTITY_CHANGED",
                    "FOP_DESTINATION_CHANGED" ->
                List.of("taskId", "changeType", "cause", "oldQty", "newQty", "oldStationId", "newStationId", "bikeNo");
            case "FOP_BIKE_NOT_FOUND" -> List.of("bikeNo", "notFoundId", "visitId", "driverId", "reportId");
            case "ITG_SOURCE_CORRECTION" -> List.of("errorClass");
            case "STN_BEACON_INSPECTION_RECEIVED" -> List.of("stationId");
            case "TNT_ACTIVATION_SUBMITTED", "TNT_ACTIVATION_ACCEPTED", "TNT_ACTIVATION_REJECTED" ->
                List.of("tenantId", "tenantName", "requestType", "rejectReason");
            case "TNT_MASTER_ISSUABLE" -> List.of("tenantId", "tenantName", "jobId");
            case "ACC_DRIVER_STOP_REJECTED_LATE" -> List.of("driverId", "rejectReason", "loadCount");
            case "ACCOUNT_SECURITY" -> List.of("action");
            default -> List.of();
        };
    }
}
