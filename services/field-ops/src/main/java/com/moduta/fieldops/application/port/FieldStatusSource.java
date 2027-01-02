package com.moduta.fieldops.application.port;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

/** F-FOP-09 10분 현장 현황(API-RNT-39)과 회수 필요 신고 목록(API-RPT-13) 조회 포트. */
public interface FieldStatusSource {
    FieldStatusSnapshot readFieldStatus();

    List<RecoveryReport> readRecoveryReports();

    record FieldStatusSnapshot(
            OffsetDateTime baseAt,
            List<StationStock> stations,
            List<StationRecoveryTarget> stationTargets,
            List<OutsideRecoveryTarget> outsideTargets) {}

    record StationStock(String stationId, int availableCount) {}

    record StationRecoveryTarget(String bikeNo, String stationId, String reason) {}

    record OutsideRecoveryTarget(
            String bikeNo, String reason, BigDecimal latitude, BigDecimal longitude, OffsetDateTime locatedAt) {}

    record RecoveryReport(String reportId, String bikeNo, String contentSummary, OffsetDateTime receivedAt) {}
}
