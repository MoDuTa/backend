package com.moduta.rental.regional.application.bike;

import static com.moduta.rental.regional.application.copy.CopyTestConfig.KEY;

import java.time.OffsetDateTime;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 자전거 조회 시험의 자료. 시각은 한국 시각이다. */
record BikeFixture(JdbcClient jdbc) {

    /** 대여소가 있으면 대기, 없으면 미배치인 자전거 */
    void addBike(String bikeNo, @Nullable String stationId) {
        jdbc.sql("""
                INSERT INTO bike_copy (bike_no, bike_version, operation_status, current_public_key)
                VALUES (:bikeNo, 1, 'ACTIVE', decode(:key, 'base64'))
                """).param("bikeNo", bikeNo).param("key", KEY).update();
        jdbc.sql("""
                INSERT INTO bike_usage (bike_no, usage_status, current_station_id, state_changed_at)
                VALUES (:bikeNo, :status, :stationId, now())
                """)
                .param("bikeNo", bikeNo)
                .param("status", stationId == null ? "UNPLACED" : "IDLE")
                .param("stationId", stationId)
                .update();
    }

    /** 미회수가 된 자전거. 이력도 한 줄 남긴다. */
    void addUnrecovered(String bikeNo, String reason, String changedAt) {
        addBike(bikeNo, null);
        jdbc.sql("UPDATE bike_usage SET usage_status = 'UNRECOVERED', unrecovered_reason = ? WHERE bike_no = ?")
                .params(reason, bikeNo)
                .update();
        addHistory(bikeNo, "IDLE", "UNRECOVERED", reason, "AUTO_LOST", changedAt);
    }

    void addHistory(
            String bikeNo,
            @Nullable String from,
            String to,
            @Nullable String reason,
            String causeType,
            String changedAt) {
        jdbc.sql("""
                INSERT INTO bike_usage_history
                    (bike_no, from_status, to_status, to_reason, to_station_id, cause_type, cause_id, changed_at)
                VALUES (:bikeNo, :from, :to, :reason, :stationId, :causeType, 'C1', :changedAt)
                """)
                .param("bikeNo", bikeNo)
                .param("from", from)
                .param("to", to)
                .param("reason", reason)
                .param("stationId", to.equals("IDLE") ? "001-S1" : null)
                .param("causeType", causeType)
                .param("changedAt", time(changedAt))
                .update();
    }

    void addLastSeen(String bikeNo, String seenAt) {
        jdbc.sql("""
                INSERT INTO bike_last_seen (bike_no, last_latitude, last_longitude, located_at, lte_received_at)
                VALUES (?, 37.5665, 126.978, ?, ?)
                """).params(bikeNo, time(seenAt), time(seenAt)).update();
    }

    /** @param appliedSeq bike가 반영한 지정 순번. 지정 순번보다 작으면 반영을 기다린다 */
    void addRestriction(String bikeNo, String reasonType, String status, long setSeq, long appliedSeq) {
        jdbc.sql("""
                INSERT INTO usage_restriction
                    (bike_no, reason_type, set_seq, applied_seq, status, occurred_at, requested_at, cleared_at)
                VALUES (:bikeNo, :reasonType, :setSeq, :appliedSeq, :status, now(), now(),
                        CASE WHEN :status = 'CLEARED' THEN now() END)
                """)
                .param("bikeNo", bikeNo)
                .param("reasonType", reasonType)
                .param("setSeq", setSeq)
                .param("appliedSeq", appliedSeq)
                .param("status", status)
                .update();
    }

    static OffsetDateTime time(String koreanTime) {
        return OffsetDateTime.parse(koreanTime + "+09:00");
    }
}
