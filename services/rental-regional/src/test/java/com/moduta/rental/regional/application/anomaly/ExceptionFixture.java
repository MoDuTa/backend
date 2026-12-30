package com.moduta.rental.regional.application.anomaly;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.BIKE;
import static com.moduta.rental.regional.application.copy.CopyTestConfig.KEY;

import com.moduta.rental.regional.domain.anomaly.AnomalyType;
import java.time.OffsetDateTime;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 예외 목록 시험의 자료. 시각은 한국 시각이다. */
record ExceptionFixture(JdbcClient jdbc) {

    static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    static final String ADMIN = "0193d4e7-1da0-7fa4-a501-f4c7b1632060";
    static final String RENTAL = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    static final String ANOMALY = "0193d4e7-1da0-7fa4-a501-f4c7b1632050";

    /** 14:00에 시작해 15:00까지 타기로 했고 요금 항목이 없어 확정을 미룬 반납. 요금 항목 없음 건도 넣는다. */
    void addPendingRental(@Nullable String userId, String endedAt) {
        addRequest(RENTAL, "CONFIRMED", null, null);
        jdbc.sql("UPDATE rent_request SET user_id = ?").param(userId).update();
        jdbc.sql("""
                INSERT INTO rental
                    (rental_id, user_id, bike_no, status, started_at, due_at, pass_id, rent_station_id, ended_at,
                     end_reason, return_station_id, is_late_return, is_fee_pending)
                VALUES (:id, :userId, :bikeNo, 'ENDED', :start, :due, 'PASS', '001-S1', :endedAt, 'RETURNED', '001-S2',
                        :endedAt > :due, true)
                """)
                .param("id", RENTAL)
                .param("userId", userId)
                .param("bikeNo", BIKE)
                .param("start", time("2026-12-19T14:00:00"))
                .param("due", time("2026-12-19T15:00:00"))
                .param("endedAt", time(endedAt))
                .update();
        addAnomaly(ANOMALY, AnomalyType.NO_FEE_ITEMS, RENTAL, endedAt);
    }

    void addAnomaly(String anomalyId, AnomalyType type, @Nullable String relatedId, String occurredAt) {
        jdbc.sql("""
                INSERT INTO anomaly (anomaly_id, anomaly_type, bike_no, related_id, evidence, occurred_at)
                VALUES (:id, :type, :bikeNo, :relatedId, '{"distanceM": 83.5}', :occurredAt)
                """)
                .param("id", anomalyId)
                .param("type", type.name())
                .param("bikeNo", BIKE)
                .param("relatedId", relatedId)
                .param("occurredAt", time(occurredAt))
                .update();
    }

    /** 자전거마다 해제 대기는 하나뿐이라, 요청 번호의 끝자리로 자전거를 나눈다. */
    void addRequest(String requestId, String status, @Nullable String escalatedAt, @Nullable String decidedBy) {
        boolean isPending = status.equals("PENDING_UNLOCK");
        jdbc.sql("""
                INSERT INTO rent_request
                    (rent_request_id, user_id, bike_no, device_key, station_id, policy_version, pass_id, ride_minutes,
                     status, approved_at, escalated_at, decision_basis, decided_at, decided_by, fail_reason)
                VALUES (:id, :userId, :bikeNo, decode(:key, 'base64'), '001-S1', 'P1', 'PASS', 60, :status, :approvedAt,
                        :escalatedAt, :basis, :decidedAt, :decidedBy, :failReason)
                """)
                .param("id", requestId)
                .param("userId", USER)
                .param("bikeNo", "001-00000" + requestId.charAt(requestId.length() - 1))
                .param("key", KEY)
                .param("status", status)
                .param("approvedAt", time("2026-12-19T14:00:00"))
                .param("escalatedAt", escalatedAt == null ? null : time(escalatedAt))
                .param("basis", isPending ? null : "DEVICE_EVENT")
                .param("decidedAt", isPending ? null : time("2026-12-19T16:00:00"))
                .param("decidedBy", decidedBy)
                .param("failReason", status.equals("FAILED") ? "UNLOCK_FAILED" : null)
                .update();
    }

    /** 30분에 1,000원, 유예시간 10분, 도난 기준 4시간 */
    void addPolicy(String policyVersion, String effectiveAt) {
        jdbc.sql("""
                INSERT INTO policy_copy
                    (policy_version, change_seq, effective_at, charge_unit_minutes, unit_fee, grace_minutes, theft_hours,
                     loss_hours)
                VALUES (?, 1, ?, 30, 1000, 10, 4, 24)
                """).params(policyVersion, time(effectiveAt)).update();
    }

    /** 운영 종료한 지자체로 만든다. */
    void endTenant() {
        jdbc.sql("""
                INSERT INTO tenant_snapshot
                    (current_status, is_rental_allowed, applied_no, applied_at, latest_change_no)
                VALUES ('ENDED', false, 1, ?, 1)
                """).param(time("2026-12-20T00:00:00")).update();
    }

    /** 운영 중이고 그 시각에 운영 종료하기로 한 지자체로 만든다. */
    void scheduleEnd(String scheduledAt) {
        jdbc.sql("""
                INSERT INTO tenant_snapshot
                    (current_status, is_rental_allowed, applied_no, applied_at, latest_change_no, reservation_no,
                     scheduled_status, is_scheduled_rental_allowed, scheduled_at)
                VALUES ('ACTIVE', true, 1, ?, 2, 1, 'ENDED', false, ?)
                """).params(time("2026-12-20T00:00:00"), time(scheduledAt)).update();
    }

    Map<String, Object> row(String sql) {
        return jdbc.sql(sql).query().singleRow();
    }

    int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }

    static OffsetDateTime time(String koreanTime) {
        return OffsetDateTime.parse(koreanTime + "+09:00");
    }
}
