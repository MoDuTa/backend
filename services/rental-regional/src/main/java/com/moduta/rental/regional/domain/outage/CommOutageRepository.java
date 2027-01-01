package com.moduta.rental.regional.domain.outage;

import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 지자체 통신 장애 기간(ERD 3.23). */
@Repository
@RequiredArgsConstructor
public class CommOutageRepository {

    private final JdbcClient jdbc;

    /** 장애를 한 번에 하나씩 판정하게 한다. 트랜잭션이 끝나면 풀린다. 잠근 뒤에 센 비율로 시작과 끝을 정해야 한다. */
    public void lockJudgement() {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(current_schema() || ':comm-outage', 0))")
                .query()
                .singleRow();
    }

    public boolean isOngoing() {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM comm_outage WHERE ended_at IS NULL)")
                .query(Boolean.class)
                .single();
    }

    /**
     * 장애를 시작한다. 직전 장애가 끝나기 전부터 끊겨 있던 자전거만 있으면 그 끝난 시각부터로 본다. 두 기간이 겹치면 같은 시간을 두 번 뺀다.
     *
     * @param since 끊긴 자전거들의 마지막 수신 가운데 가장 늦은 시각
     * @return 이미 진행 중인 장애가 있으면 비어 있다
     */
    public Optional<CommOutage> startIfAbsent(OffsetDateTime since, int lostBikeCount) {
        return jdbc.sql("""
                INSERT INTO comm_outage (started_at, lost_bike_count)
                SELECT GREATEST(:since, max(ended_at)), :lostBikeCount FROM comm_outage
                ON CONFLICT ((true)) WHERE ended_at IS NULL DO NOTHING
                RETURNING outage_id, started_at, lost_bike_count
                """)
                .param("since", since)
                .param("lostBikeCount", lostBikeCount)
                .query((rs, row) -> new CommOutage(
                        rs.getLong("outage_id"),
                        rs.getObject("started_at", OffsetDateTime.class),
                        rs.getInt("lost_bike_count")))
                .optional();
    }

    public void endIfOngoing(OffsetDateTime now) {
        jdbc.sql("UPDATE comm_outage SET ended_at = GREATEST(:now, started_at) WHERE ended_at IS NULL")
                .param("now", now)
                .update();
    }
}
