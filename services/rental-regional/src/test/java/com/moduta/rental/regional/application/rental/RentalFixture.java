package com.moduta.rental.regional.application.rental;

import com.moduta.rental.regional.application.copy.CopyTestConfig;
import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 이용 내역과 대여·반납 내역 시험의 자료. 번호는 001-R1처럼 줄여 쓰고 시각은 한국 시각이다. */
record RentalFixture(JdbcClient jdbc) {

    static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    static final String OTHER_USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632041";
    static final String BIKE = "001-000001";
    static final String OTHER_BIKE = "001-000002";
    /** 대여를 승인한 단말. 처음에는 자전거에 지금 달린 단말이다 */
    static final String KEY = CopyTestConfig.KEY;

    static final String NEW_KEY = CopyTestConfig.OTHER_KEY;

    void addBike(String bikeNo) {
        jdbc.sql("""
                INSERT INTO bike_copy (bike_no, bike_version, operation_status, current_public_key)
                VALUES (:bikeNo, 1, 'ACTIVE', decode(:key, 'base64'))
                """).param("bikeNo", bikeNo).param("key", KEY).update();
        jdbc.sql("INSERT INTO bike_usage (bike_no, state_changed_at) VALUES (?, now())")
                .param(bikeNo)
                .update();
    }

    /** 자전거의 단말을 새것으로 바꾼다. */
    void replaceDevice(String bikeNo) {
        jdbc.sql("UPDATE bike_copy SET current_public_key = decode(?, 'base64') WHERE bike_no = ?")
                .params(NEW_KEY, bikeNo)
                .update();
    }

    /** 1시간 뒤가 반납 예정인 이용 중 대여. 자전거의 이용 상태도 대여 중으로 바꾼다. */
    void addRiding(String rentalId, String bikeNo, @Nullable String userId, String startedAt) {
        addRental(rentalId, bikeNo, userId, startedAt);
        setUsage(bikeNo, "RIDING", rentalId);
    }

    void setUsage(String bikeNo, String usageStatus, @Nullable String rentalId) {
        jdbc.sql("""
                UPDATE bike_usage SET usage_status = :status, rental_id = :rentalId, current_station_id = '001-S1'
                WHERE bike_no = :bikeNo
                """)
                .param("status", usageStatus)
                .param("rentalId", rentalId)
                .param("bikeNo", bikeNo)
                .update();
    }

    void setOverdue(String rentalId) {
        jdbc.sql("UPDATE rental SET status = 'OVERDUE' WHERE rental_id = ?")
                .param(rentalId)
                .update();
    }

    /** 반납으로 끝난 대여. 요금은 아직 확정하지 않았다. */
    void addEnded(String rentalId, String bikeNo, @Nullable String userId, String startedAt, String endedAt) {
        addRental(rentalId, bikeNo, userId, startedAt);
        jdbc.sql("""
                UPDATE rental
                SET status = 'ENDED', ended_at = :endedAt, end_reason = 'RETURNED', return_station_id = '001-S2',
                    is_late_return = :endedAt > due_at
                WHERE rental_id = :rentalId
                """)
                .param("endedAt", time(endedAt))
                .param("rentalId", rentalId)
                .update();
    }

    /** 끝난 대여의 사유를 도난 전환으로 바꾼다. 종료 시각이 전환 시각이다. */
    void convertToTheft(String rentalId) {
        jdbc.sql("""
                UPDATE rental
                SET end_reason = 'THEFT_CONVERTED', theft_converted_at = ended_at, return_station_id = NULL
                WHERE rental_id = ?
                """).param(rentalId).update();
    }

    private void addRental(String rentalId, String bikeNo, @Nullable String userId, String startedAt) {
        OffsetDateTime start = time(startedAt);
        jdbc.sql("""
                INSERT INTO rent_request
                    (rent_request_id, user_id, bike_no, device_key, station_id, policy_version, pass_id, ride_minutes,
                     status, approved_at, decision_basis, decided_at)
                VALUES (:id, :userId, :bikeNo, decode(:key, 'base64'), '001-S1', 'P1', 'PASS', 60, 'CONFIRMED', :start,
                        'DEVICE_EVENT', :start)
                """)
                .param("id", rentalId)
                .param("userId", userId)
                .param("bikeNo", bikeNo)
                .param("key", KEY)
                .param("start", start)
                .update();
        jdbc.sql("""
                INSERT INTO rental (rental_id, user_id, bike_no, status, started_at, due_at, pass_id, rent_station_id)
                VALUES (:id, :userId, :bikeNo, 'RIDING', :start, :due, 'PASS', '001-S1')
                """)
                .param("id", rentalId)
                .param("userId", userId)
                .param("bikeNo", bikeNo)
                .param("start", start)
                .param("due", start.plusHours(1))
                .update();
    }

    /** 확정 요금을 더하고 대여의 확정 차수를 올린다. */
    void addFee(String rentalId, int revision, int amount) {
        jdbc.sql("""
                INSERT INTO rental_fee
                    (rental_id, revision, amount, end_reason, ended_at, correction_cause, confirmed_at)
                SELECT rental_id, :revision, :amount, end_reason, ended_at,
                       CASE WHEN :revision > 1 THEN 'REPORT_RETURN' END, ended_at
                FROM rental WHERE rental_id = :rentalId
                """)
                .param("revision", revision)
                .param("amount", amount)
                .param("rentalId", rentalId)
                .update();
        jdbc.sql("UPDATE rental SET fee_revision = ? WHERE rental_id = ?")
                .params(revision, rentalId)
                .update();
    }

    void addReport(String reportId, String reportType, String targetType, String targetId, String reportedAt) {
        jdbc.sql("""
                INSERT INTO user_report
                    (report_id, report_type, target_type, target_id, user_id, reported_at, content, latitude, longitude)
                VALUES (:reportId, :reportType, :targetType, :targetId, :userId, :reportedAt, '잠금이 안 돼요', 37.5, 127.0)
                """)
                .param("reportId", reportId)
                .param("reportType", reportType)
                .param("targetType", targetType)
                .param("targetId", targetId)
                .param("userId", USER)
                .param("reportedAt", time(reportedAt))
                .update();
    }

    void resolveReport(String reportId, String status, String resolution, String resolvedAt) {
        jdbc.sql("UPDATE user_report SET status = ?, resolution = ?, resolved_at = ? WHERE report_id = ?")
                .params(status, resolution, time(resolvedAt), reportId)
                .update();
    }

    /** 판정에 반영한 단말 사건 */
    void addEvent(
            String deviceKey,
            long eventSeq,
            String eventType,
            @Nullable String rentalId,
            String content,
            @Nullable String occurredTo) {
        addEvent(deviceKey, eventSeq, eventType, rentalId, content, occurredTo, "APPLIED");
    }

    void addEvent(
            String deviceKey,
            long eventSeq,
            String eventType,
            @Nullable String rentalId,
            String content,
            @Nullable String occurredTo,
            String handling) {
        jdbc.sql("""
                INSERT INTO device_event
                    (device_key, event_seq, bike_no, event_type, rental_id, boot_no, elapsed_ms, occurred_from,
                     occurred_to, content, received_via, received_at, handling)
                VALUES (decode(:key, 'base64'), :eventSeq, :bikeNo, :eventType, :rentalId, 1, 0, :occurredTo,
                        :occurredTo, CAST(:content AS jsonb), 'LTE', now(), :handling)
                """)
                .param("key", deviceKey)
                .param("eventSeq", eventSeq)
                .param("bikeNo", BIKE)
                .param("eventType", eventType)
                .param("rentalId", rentalId)
                .param("occurredTo", occurredTo == null ? null : time(occurredTo))
                .param("content", content)
                .param("handling", handling)
                .update();
    }

    /** 비콘을 인식하지 못해 임시잠금으로 판정한 잠금 */
    void addTempLock(String deviceKey, long eventSeq, String rentalId, String lockedAt) {
        jdbc.sql("""
                INSERT INTO lock_judgement
                    (device_key, event_seq, bike_no, rental_id, result, deny_reason, locked_at, judged_at)
                VALUES (decode(:key, 'base64'), :eventSeq, :bikeNo, :rentalId, 'TEMP_LOCKED', 'NO_BEACON', :lockedAt,
                        :lockedAt)
                """)
                .param("key", deviceKey)
                .param("eventSeq", eventSeq)
                .param("bikeNo", BIKE)
                .param("rentalId", rentalId)
                .param("lockedAt", time(lockedAt))
                .update();
    }

    /** 대여소에서 12m 떨어진 곳의 반납 판정 */
    void addReturnLock(String deviceKey, long eventSeq, String rentalId, String lockedAt) {
        jdbc.sql("""
                INSERT INTO lock_judgement
                    (device_key, event_seq, bike_no, rental_id, result, beacon_id, station_id, gps_usable_count,
                     center_latitude, center_longitude, distance_m, locked_at, judged_at)
                VALUES (decode(:key, 'base64'), :eventSeq, :bikeNo, :rentalId, 'RETURNED', 'B1', '001-S2', 5, 37.5,
                        127.0, 12, :lockedAt, :lockedAt)
                """)
                .param("key", deviceKey)
                .param("eventSeq", eventSeq)
                .param("bikeNo", BIKE)
                .param("rentalId", rentalId)
                .param("lockedAt", time(lockedAt))
                .update();
    }

    /** 1시간 동안 탄 이관 대여 */
    void addMigrated(String historyId, @Nullable String userId, String endedAt) {
        jdbc.sql("""
                INSERT INTO migrated_rental
                    (history_id, legacy_org_id, legacy_rental_id, user_id, bike_no, rent_station_id, return_station_id,
                     started_at, ended_at, end_reason, legacy_fee, legacy_fee_unit, content_hash)
                VALUES (:id, 'ORG', :id, :userId, :bikeNo, '001-S1', '001-S2', :startedAt, :endedAt, 'RETURNED', 1500,
                        'KRW', 'HASH')
                """)
                .param("id", historyId)
                .param("userId", userId)
                .param("bikeNo", BIKE)
                .param("startedAt", time(endedAt).minusHours(1))
                .param("endedAt", time(endedAt))
                .update();
    }

    static OffsetDateTime time(String koreanTime) {
        return OffsetDateTime.parse(koreanTime + "+09:00");
    }
}
