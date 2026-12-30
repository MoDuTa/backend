package com.moduta.rental.regional.domain.report;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/** 이용자 신고와 처리 결과(ERD 3.20). 신고 내용과 위치는 담지 않는다. */
public record UserReport(
        String reportId,
        ReportType reportType,
        TargetType targetType,
        OffsetDateTime reportedAt,
        String status,
        @Nullable String resolution,
        @Nullable OffsetDateTime resolvedAt) {

    /** 처리 전 신고인지 */
    public boolean isReceived() {
        return status.equals("RECEIVED");
    }

    /** 신고 종류 */
    public enum ReportType {
        /** 잠금 해제 실패 */
        UNLOCK_FAIL,
        /** 반납 확인 실패 */
        RETURN_FAIL
    }

    /** 신고 대상 */
    public enum TargetType {
        /** 대여 요청. 대여를 시작할 때 풀리지 않았다 */
        RENT_REQUEST,
        /** 대여. 잠금 해제 실패면 임시잠금이 풀리지 않았다 */
        RENTAL
    }
}
