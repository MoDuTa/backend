package com.moduta.rental.regional.domain.report;

import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;

/**
 * 새로 접수하는 이용자 신고.
 *
 * @param reportId report가 발급한 신고 번호
 * @param targetId 대여 요청 번호나 대여 번호
 * @param userId 신고한 이용자. 대상의 이용자와 같다
 * @param reportedAt report가 신고를 저장한 시각. 늦게 도착해도 이 시각을 쓴다(D-RNT-114)
 * @param lockedStationId 시민이 고른 잠근 대여소. 사본에 없는 번호일 수 있다(D-RNT-106)
 */
public record NewReport(
        String reportId,
        ReportType reportType,
        TargetType targetType,
        String targetId,
        String userId,
        OffsetDateTime reportedAt,
        @Nullable String content,
        @Nullable Position position,
        @Nullable String lockedStationId) {}
