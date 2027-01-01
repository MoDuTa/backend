package com.moduta.rental.regional.domain.bike;

import com.moduta.rental.regional.domain.outage.LteSilence;
import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * 자전거 신호가 얼마나 끊겼는지(F-RNT-20). 마지막 확인 시각이 아니라 D-RNT-241의 시작점부터 센다.
 *
 * <p>미배치, 운송 중, 정비 중인 자전거는 보지 않는다.
 */
@Repository
@RequiredArgsConstructor
public class BikeSignalRepository {

    private static final String WATCHED =
            "u.usage_status IN ('IDLE', 'RENT_PENDING', 'RIDING', 'TEMP_LOCKED', 'UNRECOVERED')";

    private static final String LTE_SINCE = "GREATEST(s.lte_received_at, u.state_changed_at)";

    /** 대여 중, 임시잠금, 미회수는 마지막 위치 확인 시각만 본다. 확인한 적이 없으면 null이고 위치를 모르는 것이다. */
    private static final String LOCATED_SINCE = """
            CASE WHEN u.usage_status IN ('IDLE', 'RENT_PENDING')
                 THEN GREATEST(s.located_at, u.state_changed_at) ELSE s.located_at END""";

    private static final String FROM_BIKES = """
            FROM bike_usage u
            LEFT JOIN bike_last_seen s ON s.bike_no = u.bike_no
            """;

    /** 통신 장애가 있던 시간을 뺀 끊긴 시간이 기준을 넘었는지. 장애를 빼기 전에도 넘어야 하므로 그것을 먼저 본다. */
    private static final String IS_LOST = """
            (%1$s) <= :now - make_interval(hours => :lossHours)
              AND :now - (%1$s) - (
                  SELECT COALESCE(sum(COALESCE(o.ended_at, :now) - GREATEST(o.started_at, (%1$s))), interval '0')
                  FROM comm_outage o
                  WHERE COALESCE(o.ended_at, :now) > (%1$s)
              ) >= make_interval(hours => :lossHours)
            """.formatted(LOCATED_SINCE);

    private final JdbcClient jdbc;

    /**
     * 지자체 통신 장애를 판정할 값. 미회수는 오래 끊겨 있는 것이 정상이라 뺀다(D-RNT-242).
     *
     * @param silentBefore 마지막 수신이 이때거나 더 앞이면 끊긴 것이다
     */
    public LteSilence countLteSilence(OffsetDateTime silentBefore) {
        return jdbc.sql("""
                SELECT count(*) AS bike_count, count(*) FILTER (WHERE b.since <= :silentBefore) AS silent_count,
                       max(b.since) FILTER (WHERE b.since <= :silentBefore) AS latest_since
                FROM (SELECT %s AS since %s WHERE %s AND u.usage_status <> 'UNRECOVERED') b
                """.formatted(LTE_SINCE, FROM_BIKES, WATCHED))
                .param("silentBefore", silentBefore)
                .query((rs, row) -> new LteSilence(
                        rs.getInt("bike_count"),
                        rs.getInt("silent_count"),
                        rs.getObject("latest_since", OffsetDateTime.class)))
                .single();
    }

    /** LTE가 끊겼는데 아직 LTE 이상을 지정하지 않은 자전거 */
    public List<String> findLteSilent(OffsetDateTime silentBefore) {
        return jdbc.sql("""
                SELECT u.bike_no %s
                WHERE %s AND %s <= :silentBefore
                  AND NOT EXISTS (SELECT 1 FROM usage_restriction r
                                  WHERE r.bike_no = u.bike_no AND r.reason_type = 'LTE_FAULT' AND r.status = 'ACTIVE')
                ORDER BY u.bike_no
                """.formatted(FROM_BIKES, WATCHED, LTE_SINCE))
                .param("silentBefore", silentBefore)
                .query(String.class)
                .list();
    }

    /** 자전거를 잠근 뒤에 다시 본다. */
    public boolean isLteSilent(String bikeNo, OffsetDateTime silentBefore) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 %s WHERE u.bike_no = :bikeNo AND %s AND %s <= :silentBefore)
                """.formatted(FROM_BIKES, WATCHED, LTE_SINCE))
                .param("bikeNo", bikeNo)
                .param("silentBefore", silentBefore)
                .query(Boolean.class)
                .single();
    }

    /** 신호가 끊겨 분실로 바꿀 대기 자전거 */
    public List<String> findLostIdle(int lossHours, OffsetDateTime now) {
        return jdbc.sql("SELECT u.bike_no %s WHERE u.usage_status = 'IDLE' AND %s ORDER BY u.bike_no"
                        .formatted(FROM_BIKES, IS_LOST))
                .param("lossHours", lossHours)
                .param("now", now)
                .query(String.class)
                .list();
    }

    /** 자전거를 잠근 뒤에 다시 본다. 그사이 대기가 아니게 됐거나 단말 증거가 왔으면 거짓이다(E3). */
    public boolean isLostIdle(String bikeNo, int lossHours, OffsetDateTime now) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 %s WHERE u.bike_no = :bikeNo AND u.usage_status = 'IDLE' AND %s)
                """.formatted(FROM_BIKES, IS_LOST))
                .param("bikeNo", bikeNo)
                .param("lossHours", lossHours)
                .param("now", now)
                .query(Boolean.class)
                .single();
    }

    /**
     * 신호 끊김 표시를 지금 값에 맞춘다(D-RNT-243). 다른 처리가 잠근 자전거는 기다리지 않고 다음 회차에 맞춘다.
     *
     * <p>끌 때는 통신 장애 시간을 빼지 않는다. 장애 시작은 지난 시각으로 남으므로 빼면 단말 증거가 오지 않았는데도 꺼져, 자동 분실된 자전거가 위치를 아는 회수
     * 대상으로 바뀐다.
     */
    public void refreshSignalLost(int lossHours, OffsetDateTime now) {
        refresh(
                true,
                "NOT u.is_signal_lost AND %s AND ((%s) IS NULL OR %s)".formatted(WATCHED, LOCATED_SINCE, IS_LOST),
                lossHours,
                now);
        refresh(
                false,
                "u.is_signal_lost AND (NOT %s OR (%s) > :now - make_interval(hours => :lossHours))"
                        .formatted(WATCHED, LOCATED_SINCE),
                lossHours,
                now);
    }

    private void refresh(boolean isSignalLost, String condition, int lossHours, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE bike_usage SET is_signal_lost = :isSignalLost
                WHERE bike_no IN (SELECT u.bike_no %s WHERE %s FOR NO KEY UPDATE OF u SKIP LOCKED)
                """.formatted(FROM_BIKES, condition))
                .param("isSignalLost", isSignalLost)
                .param("lossHours", lossHours)
                .param("now", now)
                .update();
    }
}
