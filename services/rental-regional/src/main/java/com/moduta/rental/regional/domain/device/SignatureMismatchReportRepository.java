package com.moduta.rental.regional.domain.device;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** 서명 불일치 보고(ERD 3.19). */
@Repository
@RequiredArgsConstructor
public class SignatureMismatchReportRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** 이미 받은 보고의 결과 */
    public record Stored(long reportId, RecheckResult recheckResult, boolean isCounted) {}

    /** 그 이용자가 그 자전거를 그 대여 요청으로 이미 보고한 것 */
    public Optional<Stored> find(String rentRequestId, String userId, String bikeNo) {
        return jdbc.sql("""
                SELECT report_id, recheck_result, is_counted FROM signature_mismatch_report
                WHERE rent_request_id = :rentRequestId AND user_id = :userId AND bike_no = :bikeNo
                """)
                .param("rentRequestId", rentRequestId)
                .param("userId", userId)
                .param("bikeNo", bikeNo)
                .query((rs, row) -> new Stored(
                        rs.getLong("report_id"),
                        RecheckResult.valueOf(rs.getString("recheck_result")),
                        rs.getBoolean("is_counted")))
                .optional();
    }

    /** @return 보고 번호 */
    public long insert(SignatureMismatchReport report) {
        return jdbc.sql("""
                INSERT INTO signature_mismatch_report
                    (bike_no, user_id, rent_request_id, candidate_results, recheck_result, is_counted, reported_at)
                VALUES (:bikeNo, :userId, :rentRequestId, CAST(:candidates AS jsonb), :recheckResult, :isCounted,
                        :reportedAt)
                RETURNING report_id
                """)
                .param("bikeNo", report.bikeNo())
                .param("userId", report.userId())
                .param("rentRequestId", report.rentRequestId())
                .param("candidates", json.writeValueAsString(report.candidates()))
                .param("recheckResult", report.recheckResult().name())
                .param("isCounted", report.isCounted())
                .param("reportedAt", report.reportedAt())
                .query(Long.class)
                .single();
    }

    /** {@code after} 뒤에 그 이용자가 보고한 다른 자전거. 세지 않은 보고도 넣는다. */
    public List<String> findOtherBikes(String userId, String bikeNo, OffsetDateTime after) {
        return jdbc.sql("""
                SELECT DISTINCT bike_no FROM signature_mismatch_report
                WHERE user_id = :userId AND bike_no <> :bikeNo AND reported_at > :after
                ORDER BY bike_no
                """)
                .param("userId", userId)
                .param("bikeNo", bikeNo)
                .param("after", after)
                .query(String.class)
                .list();
    }

    /** {@code after} 뒤에 그 자전거를 보고해 세어진 서로 다른 이용자 수. 탈퇴해 회원 번호를 지운 보고는 누구인지 몰라 뺀다. */
    public int countReporters(String bikeNo, OffsetDateTime after) {
        return jdbc.sql("""
                SELECT count(DISTINCT user_id) FROM signature_mismatch_report
                WHERE bike_no = :bikeNo AND is_counted AND reported_at > :after
                """)
                .param("bikeNo", bikeNo)
                .param("after", after)
                .query(Integer.class)
                .single();
    }
}
