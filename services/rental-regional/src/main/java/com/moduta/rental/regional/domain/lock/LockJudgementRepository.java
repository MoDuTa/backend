package com.moduta.rental.regional.domain.lock;

import com.moduta.rental.regional.domain.beacon.BeaconDenial;
import com.moduta.rental.regional.domain.device.EventRef;
import com.moduta.rental.regional.domain.device.Position;
import com.moduta.rental.regional.domain.device.StatusReport.BeaconId;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 잠금 판정(ERD 3.9). 잠금 한 건에 한 번만 판정하고 뒤집지 않는다. */
@Repository
@RequiredArgsConstructor
public class LockJudgementRepository {

    private final JdbcClient jdbc;

    /**
     * 앱에 다시 알려 줄 잠금의 처음 판정.
     *
     * @param denyReason 반납 불가로 판정한 잠금에만 있다
     * @param isIncomplete 레버가 덜 잠겨 판정하지 않았는지
     */
    public record LockAnswer(@Nullable String denyReason, boolean isIncomplete) {}

    /** 유일 제약이 있어 같은 잠금을 두 번 넣으면 실패한다. 단말의 행을 잠근 쪽만 부르므로 겹치지 않는다. */
    public void insert(LockJudgement judgement) {
        @Nullable ReturnVerdict verdict = judgement.verdict();
        @Nullable Position center = verdict == null ? null : verdict.position().center();
        @Nullable BeaconId other = judgement.otherBeacon();
        boolean isDenied = judgement.result() == LockResult.TEMP_LOCKED;
        jdbc.sql("""
                INSERT INTO lock_judgement
                    (device_key, event_seq, bike_no, rental_id, result, deny_reason, beacon_id, station_id,
                     gps_usable_count, center_latitude, center_longitude, distance_m, other_tenant_id, other_beacon_id,
                     locked_at, judged_at)
                VALUES (:key, :eventSeq, :bikeNo, :rentalId, :result, :denyReason, :beaconId, :stationId,
                        :usableCount, :latitude, :longitude, :distanceM, :otherTenantId, :otherBeaconId,
                        :lockedAt, :judgedAt)
                """)
                .param("key", judgement.event().key().bytes())
                .param("eventSeq", judgement.event().eventSeq())
                .param("bikeNo", judgement.bikeNo())
                .param("rentalId", judgement.rentalId())
                .param("result", judgement.result().name())
                .param(
                        "denyReason",
                        !isDenied || verdict == null || verdict.denyReason() == null
                                ? null
                                : verdict.denyReason().name())
                .param("beaconId", verdict == null ? null : verdict.beaconId())
                .param("stationId", verdict == null ? null : verdict.stationId())
                .param("usableCount", verdict == null ? 0 : verdict.position().usableCount())
                .param("latitude", center == null ? null : center.latitude())
                .param("longitude", center == null ? null : center.longitude())
                .param("distanceM", verdict == null ? null : verdict.distanceM())
                .param("otherTenantId", other == null ? null : other.tenantId())
                .param("otherBeaconId", other == null ? null : other.beaconId())
                .param("lockedAt", judgement.lockedAt())
                .param("judgedAt", judgement.judgedAt())
                .update();
    }

    /** 그 대여를 반납으로 끝낸 잠금이 이 사건보다 뒤인지. 단말이 다르면 지금 달린 단말의 잠금을 뒤로 본다(부록 B.1). */
    public boolean hasReturnAfter(String rentalId, EventRef event) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM lock_judgement j
                               LEFT JOIN bike_copy b ON b.bike_no = j.bike_no
                               WHERE j.rental_id = :rentalId AND j.result = 'RETURNED'
                                 AND CASE WHEN j.device_key = :key THEN j.event_seq > :eventSeq
                                          ELSE j.device_key = b.current_public_key END)
                """)
                .param("rentalId", rentalId)
                .param("key", event.key().bytes())
                .param("eventSeq", event.eventSeq())
                .query(Boolean.class)
                .single();
    }

    /**
     * 비콘이 없거나 확인할 수 없어 반납하지 못한 잠금. 판정한 순서로 준다.
     *
     * <p>쓸 수 있는 GPS가 모자라 가운데 위치가 없는 잠금은 어느 대여소인지 알 수 없어 뺀다(D-RNT-249).
     *
     * @param judgedFrom 이때부터
     * @param judgedBefore 이때 전까지
     */
    public List<BeaconDenial> findBeaconDenials(OffsetDateTime judgedFrom, OffsetDateTime judgedBefore) {
        return jdbc.sql("""
                SELECT judgement_id, bike_no, deny_reason, center_latitude, center_longitude, judged_at
                FROM lock_judgement
                WHERE deny_reason IN ('NO_BEACON', 'BEACON_UNKNOWN') AND center_latitude IS NOT NULL
                  AND judged_at >= :judgedFrom AND judged_at < :judgedBefore
                ORDER BY judged_at, judgement_id
                """)
                .param("judgedFrom", judgedFrom)
                .param("judgedBefore", judgedBefore)
                .query((rs, row) -> new BeaconDenial(
                        rs.getLong("judgement_id"),
                        rs.getString("bike_no"),
                        DenyReason.valueOf(rs.getString("deny_reason")),
                        new Position(rs.getBigDecimal("center_latitude"), rs.getBigDecimal("center_longitude")),
                        rs.getObject("judged_at", OffsetDateTime.class)))
                .list();
    }

    /**
     * 받아서 처리한 잠금의 처음 판정. 아직 받지 않았거나 소속이 틀려 버린 잠금이면 비어 있다.
     *
     * <p>단말 사건은 보존 기간이 지나면 지우므로(부록 B.3) 판정부터 본다. 덜 잠긴 잠금은 판정을 남기지 않아 사건으로 안다.
     */
    public Optional<LockAnswer> findAnswer(EventRef event) {
        return jdbc.sql("""
                SELECT deny_reason, false AS is_incomplete
                FROM lock_judgement
                WHERE device_key = :key AND event_seq = :eventSeq
                UNION ALL
                SELECT NULL, NOT CAST(e.content ->> 'isLeverLocked' AS boolean)
                FROM device_event e
                WHERE e.device_key = :key AND e.event_seq = :eventSeq AND e.event_type = 'LOCK_RESULT'
                  AND e.handling <> 'NOT_OWNED'
                  AND NOT EXISTS (SELECT 1 FROM lock_judgement j
                                  WHERE j.device_key = e.device_key AND j.event_seq = e.event_seq)
                """)
                .param("key", event.key().bytes())
                .param("eventSeq", event.eventSeq())
                .query((rs, row) -> new LockAnswer(rs.getString("deny_reason"), rs.getBoolean("is_incomplete")))
                .optional();
    }
}
