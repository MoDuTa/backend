package com.moduta.rental.regional.domain.device;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 단말별 확인 순번과 부팅별 시각 기준점(ERD 3.16, 3.17). */
@Repository
@RequiredArgsConstructor
public class DeviceCursorRepository {

    private final JdbcClient jdbc;

    /**
     * 단말의 행을 잠그고 돌려준다. 처음 받은 단말이면 만든다.
     *
     * <p>같은 단말의 메시지가 두 pod에 함께 와도 트랜잭션이 끝날 때까지 차례로 처리한다.
     *
     * @param bootNo 받은 메시지를 보낸 부팅
     */
    public DeviceCursor lock(DeviceKey key, String bikeNo, long bootNo) {
        return jdbc.sql("""
                INSERT INTO device_cursor (device_key, bike_no, last_boot_no) VALUES (:key, :bikeNo, :bootNo)
                ON CONFLICT (device_key) DO UPDATE
                SET last_boot_no = GREATEST(device_cursor.last_boot_no, EXCLUDED.last_boot_no)
                RETURNING ack_seq, last_boot_no = :bootNo AS is_latest_boot
                """)
                .param("key", key.bytes())
                .param("bikeNo", bikeNo)
                .param("bootNo", bootNo)
                .query((rs, row) -> new DeviceCursor(rs.getLong("ack_seq"), rs.getBoolean("is_latest_boot")))
                .single();
    }

    /**
     * 받은 메시지로 그 부팅의 기준점을 바로잡고, 메시지를 보낸 시각을 돌려준다.
     *
     * <p>가장 덜 늦게 온 메시지 하나의 범위를 쓴다. 범위를 서로 겹치면 전송 지연 상한보다 늦게 온 메시지 때문에 실제 시각이 범위를 벗어날 수 있다(D-RNT-185).
     *
     * <p>재부팅 뒤의 메시지를 이미 받았으면 이미 있는 기준점만 바로잡는다. 얼마나 늦었는지 모르는 메시지로 기준점을 만들면 그 부팅의 사건 시각이 늦은 만큼 뒤로 잡힌다.
     *
     * @return 그 부팅의 기준점이 없으면 비어 있다. 최근 부팅의 메시지면 비어 있지 않다
     */
    public Optional<TimeRange> refineAnchor(
            DeviceKey key, DeviceCursor cursor, DeviceTime sentAt, OffsetDateTime receivedAt) {
        TimeRange booted = TimeRange.bootedAt(receivedAt, sentAt.elapsedMs());
        Optional<TimeRange> anchor = jdbc.sql("""
                INSERT INTO device_boot_anchor AS a (device_key, boot_no, boot_from, boot_to)
                SELECT :key, :bootNo, :from, :to
                WHERE :isLatestBoot
                   OR EXISTS (SELECT 1 FROM device_boot_anchor WHERE device_key = :key AND boot_no = :bootNo)
                ON CONFLICT (device_key, boot_no) DO UPDATE
                SET boot_from = LEAST(a.boot_from, EXCLUDED.boot_from),
                    boot_to = LEAST(a.boot_to, EXCLUDED.boot_to)
                RETURNING boot_from, boot_to
                """)
                .param("key", key.bytes())
                .param("bootNo", sentAt.bootNo())
                .param("from", booted.from())
                .param("to", booted.to())
                .param("isLatestBoot", cursor.isLatestBoot())
                .query((rs, row) -> toRange(rs))
                .optional();
        anchor.filter(refined -> refined.to().isEqual(booted.to()))
                .ifPresent(refined -> recalculateEvents(key, sentAt.bootNo(), refined));
        return anchor.map(known -> known.plusMillis(sentAt.elapsedMs()));
    }

    /** 앞선 기준점으로 계산해 둔 사건 시각을 다시 계산한다. 판정에 이미 쓴 사건은 그때의 시각을 남긴다(R-RNT-06). */
    private void recalculateEvents(DeviceKey key, long bootNo, TimeRange anchor) {
        jdbc.sql("""
                UPDATE device_event
                SET occurred_from = :from + elapsed_ms * interval '1 millisecond',
                    occurred_to = :to + elapsed_ms * interval '1 millisecond'
                WHERE device_key = :key AND boot_no = :bootNo AND handling <> 'APPLIED'
                  AND occurred_to > :to + elapsed_ms * interval '1 millisecond'
                """)
                .param("key", key.bytes())
                .param("bootNo", bootNo)
                .param("from", anchor.from())
                .param("to", anchor.to())
                .update();
    }

    /** 단말의 시각을 서버 시각으로 계산한다. 그 부팅의 기준점이 없으면 비어 있다. */
    public Optional<TimeRange> resolve(DeviceKey key, DeviceTime time) {
        return jdbc.sql("""
                SELECT boot_from, boot_to FROM device_boot_anchor WHERE device_key = :key AND boot_no = :bootNo
                """)
                .param("key", key.bytes())
                .param("bootNo", time.bootNo())
                .query((rs, row) -> toRange(rs).plusMillis(time.elapsedMs()))
                .optional();
    }

    /**
     * 저장했거나 버린 순번이 빈 곳 없이 이어지는 데까지 확인 순번을 올린다.
     *
     * @param ackSeq 지금 확인 순번
     * @param discardedSeqs 저장하지 않고 버린 순번
     * @return 올린 뒤의 확인 순번
     */
    public long advanceAck(DeviceKey key, long ackSeq, Collection<Long> discardedSeqs) {
        long reached = jdbc.sql("""
                SELECT COALESCE(max(event_seq), :ackSeq)
                FROM (SELECT event_seq, row_number() OVER (ORDER BY event_seq) AS nth
                      FROM (SELECT event_seq FROM device_event WHERE device_key = :key
                            UNION
                            SELECT unnest(CAST(:discardedSeqs AS bigint[]))) AS handled
                      WHERE event_seq > :ackSeq) AS numbered
                WHERE event_seq = :ackSeq + nth
                """)
                .param("key", key.bytes())
                .param("ackSeq", ackSeq)
                .param("discardedSeqs", discardedSeqs.toArray(Long[]::new))
                .query(Long.class)
                .single();
        if (reached > ackSeq) {
            jdbc.sql("UPDATE device_cursor SET ack_seq = :reached WHERE device_key = :key AND ack_seq < :reached")
                    .param("key", key.bytes())
                    .param("reached", reached)
                    .update();
        }
        return reached;
    }

    private static TimeRange toRange(ResultSet rs) throws SQLException {
        return new TimeRange(
                rs.getObject("boot_from", OffsetDateTime.class), rs.getObject("boot_to", OffsetDateTime.class));
    }
}
