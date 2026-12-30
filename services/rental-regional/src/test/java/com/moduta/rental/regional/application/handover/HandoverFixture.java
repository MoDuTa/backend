package com.moduta.rental.regional.application.handover;

import com.moduta.rental.regional.application.copy.CopyTestConfig;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 철거 전 보존 시험의 원본. 시각은 한국 시각이다. */
record HandoverFixture(JdbcClient jdbc) {

    static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    static final String OPERATOR = "0193d4e7-1da0-7fa4-a501-f4c7b1632061";
    static final long END_APPLIED_NO = 42;

    static String rideId(int number) {
        return "001-0193d4e7-1da0-7fa4-a501-%012x".formatted(number);
    }

    /** 운영 종료한 지자체의 사본. 정리 완료를 받기 전이면 {@code cleanupCompletedAt}이 없다. */
    void saveTenant(String status, @Nullable String cleanupCompletedAt) {
        jdbc.sql("""
                INSERT INTO tenant_snapshot
                    (current_status, is_rental_allowed, applied_no, applied_at, latest_change_no, cleanup_completed_at)
                VALUES (:status, false, :appliedNo, '2026-12-20', 50, :cleanupCompletedAt)
                """)
                .param("status", status)
                .param("appliedNo", END_APPLIED_NO)
                .param("cleanupCompletedAt", cleanupCompletedAt == null ? null : time(cleanupCompletedAt))
                .update();
    }

    /** 12/19 14:00에 001-S1에서 빌려 15:20에 001-S2에 늦게 반납한 대여. 요금은 아직 확정하지 않았다. */
    void addEnded(int number, @Nullable String userId) {
        addRequest(number, userId);
        jdbc.sql("""
                INSERT INTO rental
                    (rental_id, user_id, bike_no, status, started_at, due_at, pass_id, rent_station_id, ended_at,
                     end_reason, return_station_id, is_late_return)
                VALUES (?, ?, '001-000001', 'ENDED', ?, ?, 'PASS', '001-S1', ?, 'RETURNED', '001-S2', true)
                """)
                .params(
                        rideId(number),
                        userId,
                        time("2026-12-19T14:00:00"),
                        time("2026-12-19T15:00:00"),
                        time("2026-12-19T15:20:00"))
                .update();
    }

    void addRiding(int number) {
        addRequest(number, USER);
        jdbc.sql("""
                INSERT INTO rental
                    (rental_id, user_id, bike_no, status, started_at, due_at, pass_id, rent_station_id)
                VALUES (?, ?, '001-000001', 'OVERDUE', ?, ?, 'PASS', '001-S1')
                """)
                .params(rideId(number), USER, time("2026-12-19T14:00:00"), time("2026-12-19T15:00:00"))
                .update();
    }

    private void addRequest(int number, @Nullable String userId) {
        jdbc.sql("""
                INSERT INTO rent_request
                    (rent_request_id, user_id, bike_no, device_key, station_id, policy_version, pass_id, ride_minutes,
                     status, approved_at, decision_basis, decided_at)
                VALUES (:id, :userId, '001-000001', decode(:key, 'base64'), '001-S1', 'P1', 'PASS', 60, 'CONFIRMED',
                        '2026-12-19', 'DEVICE_EVENT', '2026-12-19')
                """)
                .param("id", rideId(number))
                .param("userId", userId)
                .param("key", CopyTestConfig.KEY)
                .update();
    }

    /** 확정 요금을 더하고 대여의 확정 차수를 올린다. */
    void addFee(int number, int revision, int amount, @Nullable String billingResult) {
        jdbc.sql("""
                INSERT INTO rental_fee
                    (rental_id, revision, amount, end_reason, ended_at, correction_cause, confirmed_at, billing_result,
                     result_at)
                VALUES (:id, :revision, :amount, 'RETURNED', :endedAt,
                        CASE WHEN :revision > 1 THEN 'REPORT_RETURN' END, :endedAt, :billingResult,
                        CASE WHEN CAST(:billingResult AS varchar) IS NOT NULL THEN CAST(:endedAt AS timestamptz) END)
                """)
                .param("id", rideId(number))
                .param("revision", revision)
                .param("amount", amount)
                .param("endedAt", time("2026-12-19T15:20:00"))
                .param("billingResult", billingResult)
                .update();
        jdbc.sql("UPDATE rental SET fee_revision = ? WHERE rental_id = ?")
                .params(revision, rideId(number))
                .update();
    }

    /** 늦게 온 잠금 기록으로 반납 대여소를 정정한다. */
    void moveReturn(int number, String stationId) {
        jdbc.sql("UPDATE rental SET return_station_id = ? WHERE rental_id = ?")
                .params(stationId, rideId(number))
                .update();
    }

    /** 처리를 마친 반납 확인 실패 신고 */
    void addReport(int number, String reportId) {
        jdbc.sql("""
                INSERT INTO user_report
                    (report_id, report_type, target_type, target_id, user_id, reported_at, content, latitude, longitude,
                     status, resolution, resolved_at)
                VALUES (?, 'RETURN_FAIL', 'RENTAL', ?, ?, ?, '잠금이 안 돼요', 37.5, 127.0, 'FIXED', 'RETURN_FIX', ?)
                """)
                .params(reportId, rideId(number), USER, time("2026-12-19T15:10:00"), time("2026-12-19T16:00:00"))
                .update();
    }

    /** 2024년에 타고 12/1에 옮겨 온 이관 대여. 001-S3에서 빌리고 반납했다. */
    void addMigrated(int number, @Nullable String userId) {
        jdbc.sql("""
                INSERT INTO migrated_rental
                    (history_id, legacy_org_id, legacy_rental_id, user_id, bike_no, rent_station_id, return_station_id,
                     started_at, ended_at, end_reason, legacy_fee, legacy_fee_unit, content_hash, created_at)
                VALUES (:id, 'ORG', :id, :userId, '001-000001', '001-S3', '001-S3', :startedAt, :endedAt, 'RETURNED', 1500,
                        'KRW', 'HASH', :createdAt)
                """)
                .param("id", rideId(number))
                .param("userId", userId)
                .param("startedAt", time("2024-03-01T10:00:00"))
                .param("endedAt", time("2024-03-01T11:00:00"))
                .param("createdAt", time("2026-12-01T09:00:00"))
                .update();
    }

    /** 요금 미확정인 끝난 대여를 여러 건 한 번에 넣는다. */
    void addManyEnded(int count) {
        jdbc.sql("""
                INSERT INTO migrated_rental
                    (history_id, legacy_org_id, legacy_rental_id, bike_no, rent_station_id, return_station_id, started_at,
                     ended_at, end_reason, content_hash)
                SELECT '001-0193d4e7-1da0-7fa4-a501-' || lpad(to_hex(number), 12, '0'), 'ORG', number, '001-000001',
                       '001-S1', '001-S1', '2024-03-01', '2024-03-02', 'RETURNED', 'HASH'
                FROM generate_series(1, ?) AS number
                """).param(count).update();
    }

    int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    static OffsetDateTime time(String koreanTime) {
        return OffsetDateTime.parse(koreanTime + "+09:00");
    }
}
