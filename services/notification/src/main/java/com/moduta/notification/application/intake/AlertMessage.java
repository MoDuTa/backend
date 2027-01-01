package com.moduta.notification.application.intake;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/** F-NTF-03 알림 저장 및 전송. 표시 문구는 허용된 값만 사용하고 미확정 금액이나 시각을 추측하지 않는다. */
final class AlertMessage {
    private static final String DESTINATION = "작업 내역에서 방문지를 확인해 주세요.";
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("M월 d일 HH:mm").withZone(ZoneOffset.ofHours(9));

    private AlertMessage() {}

    static String body(PersonalAlert alert, Fields m, String target, String business) {
        return switch (alert) {
            case RETURN_DONE -> "%s에 반납했습니다. %s 미납 요금은 앱에서 결제해 주세요.".formatted(TIME.format(m.time("endedAt")), fee(m));
            case RETURN_DENIED -> denied(m);
            case LOCK_INCOMPLETE -> "자전거 잠금 레버를 끝까지 내려 주세요.";
            case DUE_SOON -> "반납 예정 시각은 " + TIME.format(m.time("dueAt")) + "입니다.";
            case LATE_CONFIRMED ->
                "%s번 자전거를 %s부터 대여 중입니다. 반납 예정 시각은 %s입니다."
                        .formatted(m.text("bikeNo"), TIME.format(m.time("startedAt")), TIME.format(m.time("dueAt")));
            case OVERDUE_STARTED ->
                "초과 요금 계산이 시작되었습니다. "
                        + (m.has("theftConvertAt")
                                ? "도난 전환 예정 시각은 " + TIME.format(m.time("theftConvertAt")) + "입니다."
                                : "도난 전환이 보류되었습니다.");
            case THEFT_SOON -> TIME.format(m.time("theftConvertAt")) + "에 도난으로 전환됩니다. 반납에 문제가 있으면 앱에서 신고해 주세요.";
            case THEFT_CONVERTED ->
                "도난으로 전환되어 대여가 종료되었습니다. " + fee(m) + " " + TIME.format(m.time("reportableUntil")) + "까지 신고할 수 있습니다.";
            case ADMIN_CHECKING -> "관리자가 대여 요청을 확인 중입니다. 잠금 해제 실패를 신고한 뒤 다른 자전거를 이용해 주세요.";
            case TENANT_STOPPED -> "반납은 계속 가능합니다. 지도에서 ‘반납만 가능’ 대여소를 확인해 주세요.";
            case COMM_OUTAGE ->
                TIME.format(m.time("startedAt")) + "부터 자전거 " + m.number("lostBikeCount") + "대의 통신이 끊겼습니다.";
            case BIL_CHARGE_CORRECTED ->
                "요금이 " + m.number("beforeAmount") + "원에서 " + m.number("afterAmount") + "원으로 정정되었습니다.";
            case BIL_DIFF_REFUND_COMPLETED -> "차액 " + m.number("refundAmount") + "원이 환불되었습니다.";
            case BIL_PAYMENT_SUCCEEDED -> "확인 중이던 결제가 완료되었습니다.";
            case BIL_PAYMENT_FAILED -> "확인 중이던 결제가 완료되지 않았습니다. 결제 내역을 확인해 주세요.";
            case BIL_PASS_REFUND_COMPLETED -> "이용권 환불이 완료되었습니다. 환불액은 " + m.number("amount") + "원입니다.";
            case BIL_PASS_REFUND_FAILED -> "이용권이 환불되지 않았습니다. 환불 내역을 확인해 주세요.";
            case BIL_TENANT_PAUSED ->
                "운영 중지로 이용권 사용이 제한됩니다. 이미 시작된 유효기간은 계속 흐르고, 사용 전이면 첫 유효 대여부터 시작합니다. 미납 요금이 있으면 앱의 미납 내역에서 납부해 주세요.";
            case BIL_TENANT_ENDED -> "운영 종료로 이용권을 사용할 수 없습니다. 이용권 내역에서 환불을 신청해 주세요. 미납 요금이 있으면 앱의 미납 내역에서 납부해 주세요.";
            case BIL_SUCCESSION_PASS_ISSUED ->
                m.flag("isPeriodRunning") ? "발급과 함께 유효기간이 시작되었습니다." : "첫 대여부터 유효기간이 시작됩니다.";
            case BIL_MANUAL_CHECK -> "확인이 필요한 청구 업무가 배정되었습니다.";
            case BIL_DIFF_REFUND_UNCONFIRMED -> "배정된 건의 차액 환불 결과가 확정되지 않았습니다.";
            case MIL_EARNED -> earned(m);
            case MIL_ALLOCATION_FAILED -> m.text("targetMonth") + " 마일리지 예산을 배정하지 못했습니다.";
            case MIL_BUDGET_EXHAUSTED -> m.text("targetMonth") + " 마일리지 예산이 소진되었습니다.";
            case RPT_NEW_REPORT -> "새 신고가 접수되었습니다. 신고 내역을 확인해 주세요.";
            case RPT_REPLY -> m.text("changeKind").equals("NEW") ? "신고에 새 답변이 등록되었습니다." : "신고 답변이 수정되었습니다.";
            case RPT_THEFT_HOLD_REALERT ->
                target.equals("CENTRAL_MASTER") && m.text("realertScope").equals("TENANT_AND_CENTRAL")
                        ? "도난 보류 신고가 남아 있습니다. 지자체 집계를 확인해 주세요."
                        : "도난 보류 신고가 접수된 지 24시간이 지났습니다.";
            case RPT_REPORT_CLOSED ->
                switch (m.text("closeReason")) {
                    case "UNREGISTERED_BIKE" -> "미등록 자전거로 신고가 거절되었습니다. 자전거 번호를 다시 확인해 주세요.";
                    case "INTAKE_DONE" -> "자전거가 입고되어 신고가 종료되었습니다.";
                    case "LONG_UNRECOVERED" -> "자전거가 장기간 회수되지 않아 신고가 종료되었습니다.";
                    default -> "고장 사유가 해제되어 신고가 종료되었습니다.";
                };
            case FOP_MANUAL_REASSIGNED ->
                m.text("changeType").equals("RELEASE") ? "작업 배정이 해제되었습니다." : "작업이 새로 배정되었습니다.";
            case FOP_DESTINATION_CHANGED -> "이동 중인 작업의 목적지가 변경되었습니다. " + DESTINATION;
            case FOP_URGENT_RECOVERY_ASSIGNED ->
                (m.has("bikeNo") ? "자전거 " + m.text("bikeNo") + " " : "") + "긴급 회수 작업이 배정되었습니다. " + DESTINATION;
            case FOP_QUANTITY_CHANGED -> "권장 수량이 " + m.number("oldQty") + "대에서 " + m.number("newQty") + "대로 변경되었습니다.";
            case FOP_BIKE_NOT_FOUND -> "기사가 회수 대상 자전거를 찾지 못했습니다.";
            case ITG_SOURCE_CORRECTION -> "이관 원본의 정정이 필요합니다. 예외 번호 " + business + ", 오류 분류 " + m.text("errorClass");
            case STN_BEACON_INSPECTION_RECEIVED -> "비콘 점검 건이 접수되었습니다.";
            case TNT_ACTIVATION_SUBMITTED -> "지자체의 운영 요청이 접수되었습니다.";
            case TNT_ACTIVATION_ACCEPTED -> "운영 요청이 수락되었습니다.";
            case TNT_ACTIVATION_REJECTED -> "운영 요청이 반려되었습니다.";
            case TNT_MASTER_ISSUABLE -> "지자체 MASTER 계정을 발급할 수 있습니다.";
            case ACC_DRIVER_STOP_REJECTED_LATE -> "기사 계정 중지 요청이 거절되었습니다. 계정 상태를 확인해 주세요.";
            case ACCOUNT_SECURITY ->
                switch (m.text("action")) {
                    case "SOCIAL_LINKED" -> "소셜 계정이 연결되었습니다.";
                    case "SOCIAL_UNLINKED" -> "소셜 계정 연결이 해제되었습니다.";
                    case "PHONE_CHANGED" -> "전화번호가 변경되었습니다.";
                    case "PHONE_DETACHED" -> "전화번호가 분리되었습니다.";
                    case "PASSWORD_RESET" -> "비밀번호가 재설정되었습니다.";
                    case "ACCOUNT_RECOVERED" -> "계정이 복구되었습니다.";
                    case "RECOVERY_CODE_REISSUED" -> "복구 코드가 재발급되었습니다.";
                    default -> "기존 계정이 연결되었습니다.";
                };
        };
    }

    private static String earned(Fields m) {
        long rent = m.number("rentPaid"), returned = m.number("returnPaid");
        if (rent == 0) return "반납으로 " + returned + "P가 적립되었습니다.";
        if (returned == 0) return "대여로 " + rent + "P가 적립되었습니다.";
        return "대여 " + rent + "P, 반납 " + returned + "P로 총 " + m.number("totalPaid") + "P가 적립되었습니다.";
    }

    private static String fee(Fields m) {
        return m.has("feeAmount") ? "요금은 " + m.number("feeAmount") + "원입니다." : "요금 확인 중입니다.";
    }

    private static String denied(Fields m) {
        String action = switch (m.text("denyReason")) {
            case "STATION_CLOSED" -> "이 대여소에는 지금 반납할 수 없습니다. 지도에서 반납할 수 있는 가까운 다른 대여소를 확인해 주세요.";
            case "BEACON_UNKNOWN" -> "비콘을 확인할 수 없습니다. 가까운 다른 대여소에 반납해 주세요.";
            case "OTHER_TENANT" -> "대여한 지자체의 대여소에 반납해 주세요.";
            default -> "운영 중인 대여소 비콘 가까이(약 5m)에서 잠금을 풀고 다시 잠가 주세요.";
        };
        return "자전거가 임시로 잠겨 대여는 계속됩니다. 도난 전환이 보류돼도 초과 요금은 도난 전환 예정 시각까지만 계산됩니다. " + action
                + (m.flag("isSessionDiscarded") ? " 예비 경로로 잠금을 해제해 주세요." : "");
    }
}
