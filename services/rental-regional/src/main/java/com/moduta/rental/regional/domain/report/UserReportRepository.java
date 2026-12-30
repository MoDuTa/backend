package com.moduta.rental.regional.domain.report;

import com.moduta.rental.regional.domain.report.UserReport.ReportType;
import com.moduta.rental.regional.domain.report.UserReport.TargetType;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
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
                .query((rs, row) -> new UserReport(
                        rs.getString("report_id"),
                        ReportType.valueOf(rs.getString("report_type")),
                        TargetType.valueOf(rs.getString("target_type")),
                        rs.getObject("reported_at", OffsetDateTime.class),
                        rs.getString("status"),
                        rs.getString("resolution"),
                        rs.getObject("resolved_at", OffsetDateTime.class)))
                .list();
    }
}
