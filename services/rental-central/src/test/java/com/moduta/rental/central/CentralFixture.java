package com.moduta.rental.central;

import java.time.OffsetDateTime;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;

/** 중앙 rental 시험이 함께 쓰는 자료 */
public record CentralFixture(JdbcClient jdbc) {

    public static final String USER = "0193d4e7-1da0-7fa4-a501-f4c7b1632040";
    public static final String REQUEST = "0193d4e7-1da0-7fa4-a501-f4c7b1632701";
    public static final String LATER_REQUEST = "0193d4e7-1da0-7fa4-a501-f4c7b1632702";
    public static final OffsetDateTime REQUESTED_AT = OffsetDateTime.parse("2026-12-19T18:00:00+09:00");

    /** 대여 요청이나 대여가 차지한 자리 */
    public void occupySlot(String userId) {
        jdbc.sql("""
                INSERT INTO user_slot (user_id, slot_status, tenant_id, rent_request_id, occupied_at)
                VALUES (?, 'OCCUPIED', '001', '001-0193d4e7-1da0-7fa4-a501-f4c7b1632001', now())
                """).param(userId).update();
    }

    /** 반영 대기 요금 */
    public void addBlockingFee(String userId) {
        addBlockingFee(userId, "001-0193d4e7-1da0-7fa4-a501-f4c7b1632002", OffsetDateTime.now());
    }

    public void addBlockingFee(String userId, String rentalId, OffsetDateTime registeredAt) {
        jdbc.sql("""
                INSERT INTO rental_fee_state (rental_id, tenant_id, user_id, first_amount, is_blocking, registered_at)
                VALUES (:id, left(:id, 3), :userId, 1000, true, :registeredAt)
                """)
                .param("id", rentalId)
                .param("userId", userId)
                .param("registeredAt", registeredAt)
                .update();
    }

    /** 대여 종료로 자리를 비운 기록 */
    public void addRelease(String rentRequestId, String userId) {
        jdbc.sql("""
                INSERT INTO slot_release
                    (rent_request_id, slot_seq, user_id, tenant_id, release_reason, was_occupied, released_at)
                VALUES (:id, 0, :userId, left(:id, 3), 'RENTAL_ENDED', true, now())
                """).param("id", rentRequestId).param("userId", userId).update();
    }

    /** 종료를 받은 이용 내역 */
    public void addRide(String rideId, @Nullable String userId) {
        jdbc.sql("""
                INSERT INTO ride_history
                    (ride_id, tenant_id, user_id, bike_no, started_at, ended_at, end_reason, fee_revision, fee_amount,
                     is_end_received)
                VALUES (:rideId, left(:rideId, 3), :userId, '001-000123', :startedAt, :endedAt, 'RETURNED', 1, 1000,
                        true)
                """)
                .param("rideId", rideId)
                .param("userId", userId)
                .param("startedAt", REQUESTED_AT.minusHours(2))
                .param("endedAt", REQUESTED_AT.minusHours(1))
                .update();
    }

    public Map<String, Object> slot(String userId) {
        return row("SELECT * FROM user_slot WHERE user_id = '%s'".formatted(userId));
    }

    /** 반영 대기 요금 기록 */
    public Map<String, Object> feeState(String rentalId) {
        return row("SELECT * FROM rental_fee_state WHERE rental_id = '%s'".formatted(rentalId));
    }

    public Map<String, Object> release(String rentRequestId, int slotSeq) {
        return row("SELECT * FROM slot_release WHERE rent_request_id = '%s' AND slot_seq = %d"
                .formatted(rentRequestId, slotSeq));
    }

    public Map<String, Object> lock(String withdrawalRequestId) {
        return row("SELECT * FROM withdrawal_lock WHERE withdrawal_request_id = '%s'".formatted(withdrawalRequestId));
    }

    public Map<String, Object> ride(String rideId) {
        return row("SELECT * FROM ride_history WHERE ride_id = '%s'".formatted(rideId));
    }

    public Map<String, Object> row(String sql) {
        return jdbc.sql(sql).query().singleRow();
    }

    public int count(String table) {
        return jdbc.sql("SELECT count(*) FROM " + table).query(Integer.class).single();
    }
}
