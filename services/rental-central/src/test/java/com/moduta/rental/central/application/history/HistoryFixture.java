package com.moduta.rental.central.application.history;

import com.moduta.common.core.testing.MovableClock;
import java.time.OffsetDateTime;
import java.time.ZonedDateTime;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 중앙 이용 내역 조회 시험의 자료. 번호는 001-R1처럼 줄여 쓰고 시각은 한국 시각이다. */
record HistoryFixture(JdbcClient jdbc, MovableClock clock) {

    static final String TENANT = "001";
    static final String OTHER_TENANT = "002";
    static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    static final String OTHER_USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632041";
    static final String RENT_STATION = "001-S1";
    static final String RETURN_STATION = "001-S2";

    void moveTo(String koreanTime) {
        clock.moveTo(ZonedDateTime.parse(koreanTime + "+09:00[Asia/Seoul]"));
    }

    /** 1시간 타고 반납한 대여. 요금은 첫 확정 1000원이다. */
    void addRide(String rideId, @Nullable String userId, String endedAt) {
        OffsetDateTime end = time(endedAt);
        jdbc.sql("""
                INSERT INTO ride_history
                    (ride_id, tenant_id, user_id, bike_no, started_at, due_at, ended_at, rent_station_id,
                     return_station_id, end_reason, fee_revision, fee_amount, is_end_received)
                VALUES (:rideId, left(:rideId, 3), :userId, '001-000123', :startedAt, :dueAt, :endedAt, :rentStation,
                        :returnStation, 'RETURNED', 1, 1000, true)
                """)
                .param("rideId", rideId)
                .param("userId", userId)
                .param("startedAt", end.minusHours(1))
                .param("dueAt", end.minusMinutes(20))
                .param("endedAt", end)
                .param("rentStation", RENT_STATION)
                .param("returnStation", RETURN_STATION)
                .update();
    }

    /** 최신 차수의 요금. null이면 미확정이다. */
    void setFee(String rideId, @Nullable Integer revision, @Nullable Integer amount) {
        jdbc.sql("UPDATE ride_history SET fee_revision = :revision, fee_amount = :amount WHERE ride_id = :rideId")
                .param("revision", revision)
                .param("amount", amount)
                .param("rideId", rideId)
                .update();
    }

    /** 이관 대여로 바꾼다. 차수와 반납 예정 시각이 없고 기존 요금 단위가 있다. */
    void makeMigrated(String rideId, int legacyFee) {
        jdbc.sql("""
                UPDATE ride_history
                SET fee_revision = NULL, fee_amount = :fee, legacy_fee_unit = 'KRW', due_at = NULL, is_late_return = NULL
                WHERE ride_id = :rideId
                """).param("fee", legacyFee).param("rideId", rideId).update();
    }

    /** 요금만 먼저 받은 대여 */
    void addFeeOnly(String rideId) {
        jdbc.sql("""
                INSERT INTO ride_history (ride_id, tenant_id, user_id, ended_at, end_reason, fee_revision, fee_amount)
                VALUES (:rideId, left(:rideId, 3), :userId, :endedAt, 'RETURNED', 1, 1000)
                """)
                .param("rideId", rideId)
                .param("userId", USER)
                .param("endedAt", time("2026-12-20T10:00:00"))
                .update();
    }

    /** 철거 전 보존으로 상세를 넘겨받은 상태로 바꾼다. */
    void preserve(String... rideIds) {
        for (String rideId : rideIds) {
            jdbc.sql("""
                    UPDATE ride_history
                    SET is_detail_preserved = true, rent_station_name = '시청역 1번 출구', return_station_name = '광화문 광장',
                        is_late_return = CASE WHEN legacy_fee_unit IS NULL THEN true END
                    WHERE ride_id = ?
                    """).param(rideId).update();
        }
    }

    void setEndReason(String rideId, String endReason, @Nullable String returnStationId) {
        jdbc.sql("UPDATE ride_history SET end_reason = ?, return_station_id = ? WHERE ride_id = ?")
                .params(endReason, returnStationId, rideId)
                .update();
    }

    void addFeeRevision(String rideId, int revision, int amount, @Nullable String correctionCause) {
        jdbc.sql("""
                INSERT INTO ride_fee_history
                    (ride_id, revision, amount, end_reason, ended_at, correction_cause, confirmed_at, billing_result)
                VALUES (:rideId, :revision, :amount, 'RETURNED', :endedAt, :cause, :confirmedAt, 'APPLIED')
                """)
                .param("rideId", rideId)
                .param("revision", revision)
                .param("amount", amount)
                .param("endedAt", time("2026-12-20T10:00:00"))
                .param("cause", correctionCause)
                .param("confirmedAt", time("2026-12-20T10:00:05"))
                .update();
    }

    void addReport(String rideId, String reportId, String reportedAt) {
        jdbc.sql("""
                INSERT INTO ride_report_history
                    (ride_id, report_id, report_type, reported_at, status, resolution, resolved_at)
                VALUES (:rideId, :reportId, 'RETURN_FAIL', :reportedAt, 'FIXED', 'RETURN_FIX', :resolvedAt)
                """)
                .param("rideId", rideId)
                .param("reportId", reportId)
                .param("reportedAt", time(reportedAt))
                .param("resolvedAt", time(reportedAt).plusHours(1))
                .update();
    }

    /** 검증을 통과해 상세 조회처를 중앙으로 전환한다. */
    void switchToCentral(String tenantId) {
        addVerification(tenantId, 1, true);
        switchTo(tenantId, 1, "2026-12-19T06:00:00");
    }

    /** 전환을 되돌린다. 검증도 무효가 된다. */
    void switchBack(String tenantId) {
        invalidate(tenantId, 1, "2026-12-19T07:00:00");
    }

    /** 확정한 인수 검증 한 차수. 통과하지 못한 것은 3건 가운데 1건이 빠졌다. */
    void addVerification(String tenantId, int round, boolean isPassed) {
        jdbc.sql("""
                INSERT INTO handover_verification
                    (prev_tenant_id, end_applied_no, verify_round, base_at, source_count, received_count, missing_count,
                     mismatch_count, query_results, verified_at, verified_by, is_passed)
                VALUES (:tenantId, 42, :round, :baseAt, 3, :received, :missing, 0, CAST(:queryResults AS jsonb),
                        :verifiedAt, 'ADMIN', :isPassed)
                """)
                .param("tenantId", tenantId)
                .param("round", round)
                .param("baseAt", time("2026-12-19T05:00:00"))
                .param("received", isPassed ? 3 : 2)
                .param("missing", isPassed ? 0 : 1)
                .param("queryResults", """
                        {"citizen": {"checkedCount": 2, "isSuccess": true},
                         "tenantAdmin": {"checkedCount": 3, "isSuccess": true},
                         "centralAdmin": {"checkedCount": 3, "isSuccess": %b}}
                        """.formatted(isPassed))
                .param("verifiedAt", time("2026-12-19T05:10:00"))
                .param("isPassed", isPassed)
                .update();
    }

    void switchTo(String tenantId, int round, String switchedAt) {
        jdbc.sql("UPDATE handover_verification SET switched_at = ? WHERE prev_tenant_id = ? AND verify_round = ?")
                .params(time(switchedAt), tenantId, round)
                .update();
    }

    /** 검증을 무효로 한다. 전환했으면 전환 시각도 비운다(ERD 3.43). */
    void invalidate(String tenantId, int round, String invalidatedAt) {
        jdbc.sql("""
                UPDATE handover_verification SET invalidated_at = ?, switched_at = NULL
                WHERE prev_tenant_id = ? AND verify_round = ?
                """).params(time(invalidatedAt), tenantId, round).update();
    }

    /** 아직 확정하지 않은 차수로 받아 둔 원본 요약 한 건 */
    void addDigest(String tenantId, int round) {
        jdbc.sql("""
                INSERT INTO handover_digest
                    (prev_tenant_id, end_applied_no, verify_round, base_at, ride_id, fee_revision)
                VALUES (?, 42, ?, ?, ?, 1)
                """)
                .params(tenantId, round, time("2026-12-19T05:00:00"), tenantId + "-R1")
                .update();
    }

    /** 그 차수의 묶음을 받은 시각 */
    void receiveDigestAt(int round, String receivedAt) {
        jdbc.sql("UPDATE handover_digest SET created_at = ? WHERE verify_round = ?")
                .params(time(receivedAt), round)
                .update();
    }

    /** 탈퇴 요청의 잠금 기록 */
    void addWithdrawal(String userId, String status) {
        jdbc.sql("""
                INSERT INTO withdrawal_lock (user_id, withdrawal_request_id, status, accepted_at, closed_at)
                VALUES (:userId, 'REQUEST', :status, now(), CASE WHEN :status <> 'LOCKED' THEN now() END)
                """).param("userId", userId).param("status", status).update();
    }

    void setQueryResults(String tenantId, String queryResults) {
        jdbc.sql("UPDATE handover_verification SET query_results = CAST(? AS jsonb) WHERE prev_tenant_id = ?")
                .params(queryResults, tenantId)
                .update();
    }

    static OffsetDateTime time(String koreanTime) {
        return OffsetDateTime.parse(koreanTime + "+09:00");
    }
}
