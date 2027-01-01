package com.moduta.billing.application.port;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import lombok.Builder;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;

/** 알림과 운영 경보의 요청. 업무 변경과 같은 트랜잭션에서 부른다. */
public interface AlertPort {

    /** 시민 알림(EV-BIL-03) */
    void requestUserAlert(UserAlert alert);

    /** 청구 운영 담당자 알림(EV-BIL-03). 배정된 담당 계정 하나에만 간다 */
    void requestOperatorAlert(OperatorAlert alert);

    /** ROOT 운영 경보(EV-COM-01) */
    void requestOpsAlert(OpsAlert alert);

    /** 시민 알림의 종류(API 명세서 4.2). 구현한 기능이 쓰는 값부터 둔다. */
    @Getter
    @RequiredArgsConstructor
    enum UserAlertType {
        BIL_CHARGE_CORRECTED(Duration.ofHours(24), "NORMAL"),
        BIL_DIFF_REFUND_COMPLETED(Duration.ofHours(24), "NORMAL"),
        BIL_PAYMENT_SUCCEEDED(Duration.ofHours(24), "NORMAL"),
        BIL_PAYMENT_FAILED(Duration.ofHours(24), "NORMAL"),
        BIL_PASS_REFUND_COMPLETED(Duration.ofHours(24), "NORMAL"),
        BIL_PASS_REFUND_FAILED(Duration.ofHours(24), "NORMAL"),
        BIL_SUCCESSION_PASS_ISSUED(Duration.ofHours(24), "NORMAL"),
        BIL_TENANT_PAUSED(Duration.ofDays(3), "BULK"),
        BIL_TENANT_ENDED(Duration.ofDays(3), "BULK");

        /** 업무 발생 시각부터 발송할 수 있는 기간 */
        private final Duration validity;

        private final String priority;
    }

    /** 청구 운영 담당자 알림의 종류(API 명세서 4.2) */
    enum OperatorAlertType {
        /** 확인할 건의 배정, 재배정, 해제 */
        BIL_MANUAL_CHECK,
        /** 차액 환불의 결과를 오래 모름 */
        BIL_DIFF_REFUND_UNCONFIRMED
    }

    /** 배정이 어떻게 바뀌었는지. 받는 쪽은 해제면 남은 팝업만 거두고 새 알림을 만들지 않는다 */
    enum AssignAction {
        ASSIGNED,
        REASSIGNED,
        RELEASED
    }

    /** 운영 경보의 종류(API 명세서 4.3) */
    enum OpsAlertType {
        BIL_CORRECTION_REJECTED,
        BIL_CHARGE_CONFLICT,
        BIL_PAYMENT_RESULT_MISMATCH,
        BIL_REFUND_RESULT_MISMATCH,
        BIL_CHECK_OVERDUE,
        BIL_WITHDRAWAL_CONFLICT,
        BIL_USAGE_MARK_STALE
    }

    /**
     * 시민 알림 하나.
     *
     * @param causeId 받는 쪽이 같은 알림을 한 번만 처리하는 기준
     * @param businessId 화면을 고를 때 쓰는 업무 번호
     * @param params 문구에 필요한 값
     */
    record UserAlert(
            UserAlertType type,
            String userId,
            String tenantId,
            String causeId,
            String businessId,
            OffsetDateTime occurredAt,
            Map<String, ?> params) {}

    /**
     * 청구 운영 담당자 알림 하나. 받는 쪽은 종류, 건 번호, 배정 변경 순서, 담당 계정이 같으면 한 번만 처리한다.
     *
     * @param tenantId 지자체를 모르는 건이면 null
     * @param assigneeId 알릴 담당 계정. 해제면 null
     * @param assigneeVersion 배정 당시의 계정 상태 버전. 해제면 null
     * @param action 배정이 바뀐 알림이 아니면 null
     * @param previousAssigneeId 재배정과 해제에만 있다
     * @param params 문구에 필요한 값. 회원 번호와 금액은 넣지 않는다
     */
    @Builder
    record OperatorAlert(
            OperatorAlertType type,
            String caseId,
            @Nullable String tenantId,
            @Nullable String assigneeId,
            @Nullable Long assigneeVersion,
            long assignSeq,
            @Nullable AssignAction action,
            @Nullable String previousAssigneeId,
            OffsetDateTime occurredAt,
            Map<String, ?> params) {}

    /**
     * 운영 경보 하나.
     *
     * @param tenantId 여러 지자체의 일을 하나로 묶었거나 회원 단위의 일이면 null
     * @param params 문구에 필요한 값. 회원 번호와 금액은 넣지 않는다
     */
    record OpsAlert(
            OpsAlertType type,
            @Nullable String tenantId,
            String causeId,
            String businessId,
            OffsetDateTime occurredAt,
            Map<String, ?> params) {}
}
