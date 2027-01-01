package com.moduta.rental.regional.domain.bike;

import com.moduta.rental.regional.domain.device.DeviceKey;
import com.moduta.rental.regional.domain.device.EventRef;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 자전거 이용 정보와 이용 상태 변경 이력(ERD 3.11, 3.13). */
@Repository
@RequiredArgsConstructor
public class BikeUsageRepository {

    private final JdbcClient jdbc;

    /** 이용 정보가 없는 자전거면 미배치로 만들고 현재 대여소는 비운다. 이력도 남긴다. */
    public void createIfAbsent(String bikeNo, OffsetDateTime now) {
        int created = jdbc.sql("""
                INSERT INTO bike_usage (bike_no, usage_status, state_changed_at) VALUES (:bikeNo, 'UNPLACED', :now)
                ON CONFLICT (bike_no) DO NOTHING
                """).param("bikeNo", bikeNo).param("now", now).update();
        if (created == 1) {
            jdbc.sql("""
                    INSERT INTO bike_usage_history (bike_no, to_status, cause_type, changed_at)
                    VALUES (:bikeNo, 'UNPLACED', 'REGISTERED', :now)
                    """).param("bikeNo", bikeNo).param("now", now).update();
        }
    }

    /**
     * 이용 정보를 잠그고, 대기 중이면 놓여 있는 대여소를 돌려준다.
     *
     * <p>{@code FOR UPDATE}로 잠그면 외래 키로 이 자전거를 가리키는 행(마지막 수신 시각)을 넣은 단말 메시지와 서로 기다린다.
     */
    public Optional<String> lockAndFindIdleStation(String bikeNo) {
        return jdbc.sql("""
                SELECT CASE WHEN usage_status = 'IDLE' THEN current_station_id END
                FROM bike_usage WHERE bike_no = :bikeNo
                FOR NO KEY UPDATE
                """)
                .param("bikeNo", bikeNo)
                .query((rs, row) -> Optional.ofNullable(rs.getString(1)))
                .single();
    }

    /** 이용 정보를 잠그고 읽는다. 잠그는 방식은 {@link #lockAndFindIdleStation}과 같다. */
    public BikeUsage getForUpdate(String bikeNo) {
        return get(bikeNo, "FOR NO KEY UPDATE");
    }

    /** 이용 정보를 잠그지 않고 읽는다. */
    public BikeUsage get(String bikeNo) {
        return get(bikeNo, "");
    }

    private BikeUsage get(String bikeNo, String lock) {
        return jdbc.sql("""
                SELECT usage_status, unrecovered_reason, lost_cause, pre_lost_station_id, current_station_id,
                       rent_request_id, rental_id, is_long_unrecovered, state_changed_at, encode(state_device_key, 'base64') AS state_device_key,
                       state_event_seq
                FROM bike_usage WHERE bike_no = :bikeNo
                """ + lock)
                .param("bikeNo", bikeNo)
                .query((rs, row) -> new BikeUsage(
                        bikeNo,
                        UsageStatus.valueOf(rs.getString("usage_status")),
                        rs.getString("unrecovered_reason"),
                        rs.getString("lost_cause"),
                        rs.getString("pre_lost_station_id"),
                        rs.getString("current_station_id"),
                        rs.getString("rent_request_id"),
                        rs.getString("rental_id"),
                        rs.getBoolean("is_long_unrecovered"),
                        rs.getObject("state_changed_at", OffsetDateTime.class),
                        toStateEvent(rs)))
                .single();
    }

    private static @Nullable EventRef toStateEvent(ResultSet rs) throws SQLException {
        @Nullable String key = rs.getString("state_device_key");
        return key == null ? null : new EventRef(DeviceKey.of(key), rs.getLong("state_event_seq"));
    }

    /**
     * 잠근 자전거를 미회수가 아닌 상태로 옮기고 이력을 남긴다. 미회수일 때만 쓰는 값은 비우고, 장기 미회수였으면 변경 차수를 올린다.
     *
     * @param causeId 스캔 고유값처럼 계기가 된 요청의 번호
     * @return 옮긴 뒤의 장기 미회수 변경 차수
     */
    public long move(
            BikeUsage before,
            UsageStatus to,
            @Nullable String toStationId,
            UsageCause cause,
            String causeId,
            OffsetDateTime now) {
        return move(before, to, toStationId, cause, causeId, null, now);
    }

    /**
     * 잠근 미회수 자전거를 찾은 대여소의 대기로 되돌린다.
     *
     * @param causeId 계기가 된 대여의 번호. 관리자 처리나 상태 보고로 찾았으면 없다
     * @param note 관리자가 처리했을 때만 있다
     * @return 옮긴 뒤의 장기 미회수 변경 차수
     */
    public long restore(
            BikeUsage before,
            String stationId,
            UsageCause cause,
            @Nullable String causeId,
            @Nullable AdminNote note,
            OffsetDateTime now) {
        return move(before, UsageStatus.IDLE, stationId, cause, causeId, note, now);
    }

    private long move(
            BikeUsage before,
            UsageStatus to,
            @Nullable String toStationId,
            UsageCause cause,
            @Nullable String causeId,
            @Nullable AdminNote note,
            OffsetDateTime now) {
        long longChangeSeq = jdbc.sql("""
                UPDATE bike_usage
                SET usage_status = :to, current_station_id = :toStationId, state_changed_at = :now,
                    unrecovered_reason = NULL, lost_cause = NULL, pre_lost_station_id = NULL,
                    recovery_failed_at = NULL, is_long_unrecovered = false, long_resend_at = NULL,
                    is_signal_lost = false,
                    long_change_seq = long_change_seq + CASE WHEN is_long_unrecovered THEN 1 ELSE 0 END
                WHERE bike_no = :bikeNo
                RETURNING long_change_seq
                """)
                .param("bikeNo", before.bikeNo())
                .param("to", to.name())
                .param("toStationId", toStationId)
                .param("now", now)
                .query(Long.class)
                .single();
        addHistory(before, to, null, toStationId, cause, causeId, note, now);
        return longChangeSeq;
    }

    /** 잠근 대기 자전거를 대여 처리 중으로 바꾼다. 확정될 때까지 현재 대여소는 그대로 둔다. */
    public void reserve(BikeUsage before, String rentRequestId, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE bike_usage
                SET usage_status = 'RENT_PENDING', rent_request_id = :rentRequestId, state_changed_at = :now
                WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", before.bikeNo())
                .param("rentRequestId", rentRequestId)
                .param("now", now)
                .update();
        addHistory(
                before,
                UsageStatus.RENT_PENDING,
                null,
                before.currentStationId(),
                UsageCause.RENT_APPROVED,
                rentRequestId,
                now);
    }

    /**
     * 잠근 자전거를 대여 중으로 바꾸고 현재 대여소를 비운다.
     *
     * @param cause 대여 확정이면 {@code RENT_CONFIRMED}, 실패로 정한 뒤 늦은 열림이면 {@code LATE_OPEN}
     */
    public void startRide(BikeUsage before, String rentalId, UsageCause cause, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE bike_usage
                SET usage_status = 'RIDING', rent_request_id = NULL, rental_id = :rentalId, current_station_id = NULL,
                    state_changed_at = :now
                WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", before.bikeNo())
                .param("rentalId", rentalId)
                .param("now", now)
                .update();
        addHistory(before, UsageStatus.RIDING, null, null, cause, rentalId, now);
    }

    /** 반납 불가인 대여 중 자전거를 임시잠금으로 바꾼다. 이미 임시잠금이면 이용 상태 반영 순번만 올린다(부록 B.1). */
    public void lockTemporarily(BikeUsage before, String rentalId, EventRef event, OffsetDateTime now) {
        applyEvent(before, UsageStatus.TEMP_LOCKED, UsageCause.TEMP_LOCKED, rentalId, event, now);
    }

    /** 임시잠금을 푼 자전거를 대여 중으로 바꾼다. 이미 대여 중이면 이용 상태 반영 순번만 올린다. */
    public void unlockTemporarily(BikeUsage before, String rentalId, EventRef event, OffsetDateTime now) {
        applyEvent(before, UsageStatus.RIDING, UsageCause.TEMP_UNLOCKED, rentalId, event, now);
    }

    private void applyEvent(
            BikeUsage before, UsageStatus to, UsageCause cause, String rentalId, EventRef event, OffsetDateTime now) {
        boolean isChanged = before.status() != to;
        jdbc.sql("""
                UPDATE bike_usage
                SET usage_status = :to, state_changed_at = CASE WHEN :isChanged THEN :now ELSE state_changed_at END,
                    state_device_key = :key, state_event_seq = :eventSeq
                WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", before.bikeNo())
                .param("to", to.name())
                .param("isChanged", isChanged)
                .param("now", now)
                .param("key", event.key().bytes())
                .param("eventSeq", event.eventSeq())
                .update();
        if (isChanged) {
            addHistory(before, to, null, null, cause, rentalId, now);
        }
    }

    /** 반납한 자전거를 대기로 바꾸고 반납한 대여소에 둔다. */
    public void finishRide(BikeUsage before, String rentalId, String stationId, EventRef event, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE bike_usage
                SET usage_status = 'IDLE', rental_id = NULL, current_station_id = :stationId, state_changed_at = :now,
                    state_device_key = :key, state_event_seq = :eventSeq
                WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", before.bikeNo())
                .param("stationId", stationId)
                .param("now", now)
                .param("key", event.key().bytes())
                .param("eventSeq", event.eventSeq())
                .update();
        addHistory(before, UsageStatus.IDLE, null, stationId, UsageCause.RETURNED, rentalId, now);
    }

    /** 신고 처리로 끝낸 대여의 자전거를 대기로 바꾸고 그 대여소에 둔다. 단말 사건이 아니므로 이용 상태 반영 순번은 그대로 둔다. */
    public void finishRideByAdmin(
            BikeUsage before, String stationId, String decisionId, AdminNote note, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE bike_usage
                SET usage_status = 'IDLE', rental_id = NULL, current_station_id = :stationId, state_changed_at = :now
                WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", before.bikeNo())
                .param("stationId", stationId)
                .param("now", now)
                .update();
        addHistory(before, UsageStatus.IDLE, null, stationId, UsageCause.ADMIN_FIX, decisionId, note, now);
    }

    /**
     * 실패로 정한 대여 요청의 자전거를 대기로 되돌린다.
     *
     * @param decidedAt 대여 요청의 실패 시각. 같은 값이어야 늦은 열림 때 그사이 바뀌지 않았음을 안다(D-RNT-152)
     */
    public void cancelReservation(BikeUsage before, String rentRequestId, OffsetDateTime decidedAt) {
        jdbc.sql("""
                UPDATE bike_usage
                SET usage_status = 'IDLE', rent_request_id = NULL, state_changed_at = :decidedAt
                WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", before.bikeNo())
                .param("decidedAt", decidedAt)
                .update();
        addHistory(
                before,
                UsageStatus.IDLE,
                null,
                before.currentStationId(),
                UsageCause.RENT_FAILED,
                rentRequestId,
                decidedAt);
    }

    /** 잠근 대기 자전거를 회수 실패로 분실 처리한다. 놓여 있던 대여소를 남긴다. */
    public void loseByRecoveryFailure(BikeUsage before, String causeId, OffsetDateTime now) {
        loseIdle(before, "RECOVERY_FAIL", false, UsageCause.RECOVERY_FAIL, causeId, now);
    }

    /** 관리자가 현장에서 찾지 못한 대기 자전거를 분실 처리한다. 놓여 있던 대여소를 남긴다. */
    public void loseByNotFound(BikeUsage before, String decisionId, OffsetDateTime now) {
        loseIdle(before, "NOT_FOUND", false, UsageCause.NOT_FOUND, decisionId, now);
    }

    /** 신호가 끊긴 대기 자전거를 자동 분실 처리한다. 위치를 아는 회수 대상으로 보이지 않게 신호 끊김 표시도 함께 켠다(D-RNT-243). */
    public void loseBySignal(BikeUsage before, OffsetDateTime now) {
        loseIdle(before, "AUTO", true, UsageCause.AUTO_LOST, null, now);
    }

    private void loseIdle(
            BikeUsage before,
            String lostCause,
            boolean isSignalLost,
            UsageCause cause,
            @Nullable String causeId,
            OffsetDateTime now) {
        jdbc.sql("""
                UPDATE bike_usage
                SET usage_status = 'UNRECOVERED', unrecovered_reason = 'LOST', lost_cause = :lostCause,
                    pre_lost_station_id = current_station_id, current_station_id = NULL, state_changed_at = :now,
                    is_signal_lost = is_signal_lost OR :isSignalLost
                WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", before.bikeNo())
                .param("lostCause", lostCause)
                .param("isSignalLost", isSignalLost)
                .param("now", now)
                .update();
        addHistory(before, UsageStatus.UNRECOVERED, "LOST", null, cause, causeId, null, now);
    }

    /** 잠근 대기 자전거의 현재 대여소를 바로잡는다. 이용 상태는 그대로다. */
    public void relocate(BikeUsage before, String stationId, String decisionId, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE bike_usage SET current_station_id = :stationId, state_changed_at = :now
                WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", before.bikeNo())
                .param("stationId", stationId)
                .param("now", now)
                .update();
        addHistory(before, before.status(), null, stationId, UsageCause.LOCATION_FIX, decisionId, now);
    }

    /** 도난 전환한 대여의 자전거를 미회수(도난)로 바꾼다. */
    public void loseByTheft(BikeUsage before, String rentalId, OffsetDateTime now) {
        loseRiding(before, "THEFT", UsageCause.THEFT_CONVERTED, rentalId, null, now);
    }

    /** 대여자가 도난을 신고한 자전거를 미회수(도난)로 바꾼다. */
    public void loseByTheftReport(BikeUsage before, String reportId, OffsetDateTime now) {
        loseRiding(before, "THEFT", UsageCause.THEFT_REPORTED, reportId, null, now);
    }

    /** 임시잠금이 풀리지 않아 종료 후 점검으로 끝낸 자전거를 미회수(해제 실패)로 바꾼다. */
    public void loseByUnlockFailure(BikeUsage before, String decisionId, AdminNote note, OffsetDateTime now) {
        loseRiding(before, "UNLOCK_FAIL", UsageCause.ADMIN_FIX, decisionId, note, now);
    }

    /** 대여 중과 임시잠금에는 현재 대여소가 없어 남길 분실 전 대여소도 없다. */
    private void loseRiding(
            BikeUsage before,
            String reason,
            UsageCause cause,
            String causeId,
            @Nullable AdminNote note,
            OffsetDateTime now) {
        jdbc.sql("""
                UPDATE bike_usage
                SET usage_status = 'UNRECOVERED', unrecovered_reason = :reason, rental_id = NULL, state_changed_at = :now
                WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", before.bikeNo())
                .param("reason", reason)
                .param("now", now)
                .update();
        addHistory(before, UsageStatus.UNRECOVERED, reason, null, cause, causeId, note, now);
    }

    /** 미회수 자전거를 장기 미회수로 표시하고 변경 차수를 올린다. 신고가 늦게 와도 신고 시각은 앞으로 돌아가지 않는다. */
    public LongUnrecovered markLongUnrecovered(String bikeNo, OffsetDateTime reportedAt, OffsetDateTime resendAt) {
        return jdbc.sql("""
                UPDATE bike_usage
                SET is_long_unrecovered = true, long_change_seq = long_change_seq + 1, long_resend_at = :resendAt,
                    recovery_failed_at = GREATEST(recovery_failed_at, :reportedAt)
                WHERE bike_no = :bikeNo
                RETURNING long_change_seq, recovery_failed_at
                """)
                .param("bikeNo", bikeNo)
                .param("reportedAt", reportedAt)
                .param("resendAt", resendAt)
                .query((rs, row) -> new LongUnrecovered(
                        bikeNo,
                        true,
                        rs.getLong("long_change_seq"),
                        rs.getObject("recovery_failed_at", OffsetDateTime.class)))
                .single();
    }

    /** 다시 보낼 때가 된 장기 미회수 표시. 오래 기다린 것부터 준다. */
    public List<LongResend> findDueLongResends(OffsetDateTime now) {
        return jdbc.sql("""
                SELECT u.bike_no, u.long_change_seq, u.recovery_failed_at, u.long_resend_at,
                       (SELECT max(e.processed_at) FROM external_request e
                        WHERE e.bike_no = u.bike_no AND e.request_type = 'RECOVERY_FAIL'
                          AND e.result_code = 'APPLIED') AS failure_processed_at
                FROM bike_usage u
                WHERE u.long_resend_at <= :now AND u.is_long_unrecovered
                ORDER BY u.long_resend_at
                """)
                .param("now", now)
                .query((rs, row) -> new LongResend(
                        new LongUnrecovered(
                                rs.getString("bike_no"),
                                true,
                                rs.getLong("long_change_seq"),
                                rs.getObject("recovery_failed_at", OffsetDateTime.class)),
                        rs.getObject("long_resend_at", OffsetDateTime.class),
                        rs.getObject("failure_processed_at", OffsetDateTime.class)))
                .list();
    }

    /** 다시 보낼 시각을 다음으로 옮긴다. 0이면 다른 pod가 먼저 보냈거나 그사이 표시가 바뀌었다. */
    public int moveLongResendIfUnchanged(LongResend due, @Nullable OffsetDateTime next) {
        return jdbc.sql("""
                UPDATE bike_usage SET long_resend_at = :next
                WHERE bike_no = :bikeNo AND long_resend_at = :resendAt AND is_long_unrecovered
                  AND long_change_seq = :changeSeq
                """)
                .param("bikeNo", due.change().bikeNo())
                .param("resendAt", due.resendAt())
                .param("changeSeq", due.change().changeSeq())
                .param("next", next)
                .update();
    }

    /**
     * 그때 대여 요청도 대여도 없었는지.
     *
     * @param time 이용 상태가 바뀐 때가 이보다 뒤면 그때의 상태를 알 수 없어 거짓이다
     */
    public boolean hadNoRental(String bikeNo, OffsetDateTime time) {
        return jdbc.sql("""
                SELECT rent_request_id IS NULL AND rental_id IS NULL AND state_changed_at < :time
                FROM bike_usage WHERE bike_no = :bikeNo
                """)
                .param("bikeNo", bikeNo)
                .param("time", time)
                .query(Boolean.class)
                .single();
    }

    /** LTE 이상을 지정한 시각을 남긴다. */
    public void markLteFault(String bikeNo, OffsetDateTime now) {
        jdbc.sql("UPDATE bike_usage SET lte_fault_at = :now WHERE bike_no = :bikeNo")
                .param("bikeNo", bikeNo)
                .param("now", now)
                .update();
    }

    /** LTE 이상을 지정한 시각을 지운다. */
    public void clearLteFault(String bikeNo) {
        jdbc.sql("UPDATE bike_usage SET lte_fault_at = NULL WHERE bike_no = :bikeNo")
                .param("bikeNo", bikeNo)
                .update();
    }

    private void addHistory(
            BikeUsage before,
            UsageStatus to,
            @Nullable String toReason,
            @Nullable String toStationId,
            UsageCause cause,
            String causeId,
            OffsetDateTime now) {
        addHistory(before, to, toReason, toStationId, cause, causeId, null, now);
    }

    private void addHistory(
            BikeUsage before,
            UsageStatus to,
            @Nullable String toReason,
            @Nullable String toStationId,
            UsageCause cause,
            @Nullable String causeId,
            @Nullable AdminNote note,
            OffsetDateTime now) {
        jdbc.sql("""
                INSERT INTO bike_usage_history
                    (bike_no, from_status, to_status, to_reason, from_station_id, to_station_id, cause_type, cause_id,
                     actor_id, memo, changed_at)
                VALUES (:bikeNo, :from, :to, :toReason, :fromStationId, :toStationId, :cause, :causeId,
                        :actorId, :memo, :now)
                """)
                .param("bikeNo", before.bikeNo())
                .param("from", before.status().name())
                .param("to", to.name())
                .param("toReason", toReason)
                .param("fromStationId", before.currentStationId())
                .param("toStationId", toStationId)
                .param("cause", cause.name())
                .param("causeId", causeId)
                .param("actorId", note == null ? null : note.adminId())
                .param("memo", note == null ? null : note.memo())
                .param("now", now)
                .update();
    }
}
