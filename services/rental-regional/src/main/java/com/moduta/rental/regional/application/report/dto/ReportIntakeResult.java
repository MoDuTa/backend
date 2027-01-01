package com.moduta.rental.regional.application.report.dto;

import com.moduta.rental.regional.domain.request.RejectCode;
import org.jspecify.annotations.Nullable;

/**
 * 잠금 해제 실패나 반납 확인 실패 신고를 반영한 결과.
 *
 * @param rejectCode 거절했을 때만 있다
 * @param existingReportId 처리 전 신고가 있어 반영하지 않았을 때 그 신고의 번호
 * @param bikeNo 대상의 자전거. 거절해도 대상을 찾았으면 있다
 * @param isTheftHold 대상의 대여가 도난 보류 중인지
 * @param isReleaseLimited 자리 비우기 한도에 걸려 자리를 비우지 않았는지
 * @param isRidingAtReport 신고할 때 대여 중이었는지(D-RNT-235)
 */
public record ReportIntakeResult(
        String reportId,
        Outcome outcome,
        @Nullable RejectCode rejectCode,
        @Nullable String existingReportId,
        @Nullable String bikeNo,
        boolean isTheftHold,
        boolean isReleaseLimited,
        boolean isRidingAtReport) {

    /** 반영한 결과(API-RNT-28·29 {@code result}) */
    public enum Outcome {
        /** 이용자 선점 자리를 비움 */
        SLOT_RELEASED,
        /** 도난 보류 */
        THEFT_HOLD,
        /** 신고만 접수 */
        RECEIVED_ONLY,
        /** 같은 대상에 처리 전 신고가 있어 반영하지 않음 */
        ALREADY_PENDING,
        /** 거절 */
        REJECTED
    }

    /** 신고를 남겼는지 */
    public boolean isAccepted() {
        return switch (outcome) {
            case SLOT_RELEASED, THEFT_HOLD, RECEIVED_ONLY -> true;
            case ALREADY_PENDING, REJECTED -> false;
        };
    }
}
