package com.moduta.rental.regional.domain.report;

import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 이용자 신고(ERD 3.20). */
@Repository
@RequiredArgsConstructor
public class UserReportRepository {

    private final JdbcClient jdbc;

    /** 그 대여의 신고. 대여 요청 번호와 대여 번호가 같아 대여 요청을 대상으로 한 신고도 함께 나온다. 신고한 순서다. */
    public List<UserReport> findByRental(String rentalId) {
        return jdbc.sql("SELECT * FROM user_report WHERE target_id = :rentalId ORDER BY reported_at, report_id")
                .param("rentalId", rentalId)
                .query((rs, row) -> toReport(rs))
                .list();
    }

    public Optional<StoredReport> find(String reportId) {
        return find(reportId, "");
    }

    /** 잠그고 읽는다. 대여 요청, 대여, 자전거를 잠근 뒤에 부른다(ERD 3.21). */
    public Optional<StoredReport> findForUpdate(String reportId) {
        return find(reportId, " FOR UPDATE");
    }

    private Optional<StoredReport> find(String reportId, String lock) {
        return jdbc.sql("SELECT * FROM user_report WHERE report_id = :reportId" + lock)
                .param("reportId", reportId)
                .query((rs, row) ->
                        new StoredReport(toReport(rs), rs.getString("target_id"), rs.getString("decision_id")))
                .optional();
    }

    /** 그 대상의 처리 전 신고 번호. 많아야 하나다. */
    public Optional<String> findReceivedId(String targetId) {
        return jdbc.sql("SELECT report_id FROM user_report WHERE target_id = :targetId AND status = 'RECEIVED'")
                .param("targetId", targetId)
                .query(String.class)
                .optional();
    }

    /** 그 이용자가 {@code after} 뒤에 낸 신고로 자리를 비운 횟수 */
    public int countSlotReleases(String userId, OffsetDateTime after) {
        return jdbc.sql("""
                SELECT count(*) FROM user_report
                WHERE user_id = :userId AND is_slot_released AND reported_at > :after
                """)
                .param("userId", userId)
                .param("after", after)
                .query(Integer.class)
                .single();
    }

    /** 신고를 남긴다. 0이면 같은 신고 번호가 이미 있다. */
    public int insertIfAbsent(NewReport report, boolean isTheftHold, boolean isSlotReleased) {
        @Nullable Position position = report.position();
        return jdbc.sql("""
                INSERT INTO user_report
                    (report_id, report_type, target_type, target_id, user_id, reported_at, content, latitude, longitude,
                     locked_station_id, is_theft_hold, is_slot_released)
                VALUES (:reportId, :reportType, :targetType, :targetId, :userId, :reportedAt, :content, :latitude,
                        :longitude, :lockedStationId, :isTheftHold, :isSlotReleased)
                ON CONFLICT (report_id) DO NOTHING
                """)
                .param("reportId", report.reportId())
                .param("reportType", report.reportType().name())
                .param("targetType", report.targetType().name())
                .param("targetId", report.targetId())
                .param("userId", report.userId())
                .param("reportedAt", report.reportedAt())
                .param("content", report.content())
                .param("latitude", position == null ? null : position.latitude())
                .param("longitude", position == null ? null : position.longitude())
                .param("lockedStationId", report.lockedStationId())
                .param("isTheftHold", isTheftHold)
                .param("isSlotReleased", isSlotReleased)
                .update();
    }

    /** 대여가 확정된 대여 요청에 처리 전 신고가 있으면 도난 보류를 걸었다고 남긴다(D-RNT-247). 0이면 처리 전 신고가 없다. */
    public int holdTheftIfReceived(String targetId) {
        return jdbc.sql(
                        "UPDATE user_report SET is_theft_hold = true WHERE target_id = :targetId AND status = 'RECEIVED'")
                .param("targetId", targetId)
                .update();
    }

    /** 신고를 닫는다. 보정 없이 종료가 아니면 보정 완료다. */
    public void resolve(
            String reportId, Resolution resolution, String decisionId, String handlerId, OffsetDateTime resolvedAt) {
        jdbc.sql("""
                UPDATE user_report
                SET status = :status, resolution = :resolution, decision_id = :decisionId, resolved_by = :handlerId,
                    resolved_at = :resolvedAt
                WHERE report_id = :reportId
                """)
                .param("reportId", reportId)
                .param("status", resolution == Resolution.NO_FIX ? "CLOSED" : "FIXED")
                .param("resolution", resolution.name())
                .param("decisionId", decisionId)
                .param("handlerId", handlerId)
                .param("resolvedAt", resolvedAt)
                .update();
    }

    private static UserReport toReport(ResultSet rs) throws SQLException {
        return new UserReport(
                rs.getString("report_id"),
                ReportType.valueOf(rs.getString("report_type")),
                TargetType.valueOf(rs.getString("target_type")),
                rs.getObject("reported_at", OffsetDateTime.class),
                rs.getString("status"),
                rs.getString("resolution"),
                rs.getObject("resolved_at", OffsetDateTime.class));
    }
}
