package com.moduta.prediction.domain.usage;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 이용 기록(ERD 3.6). */
@Repository
@RequiredArgsConstructor
public class UsageEventRepository {

    private final JdbcClient jdbc;

    /** 대여 한 건에 대여 기록 하나, 반납 기록 하나만 남긴다. 0이면 이미 남긴 것이다. */
    public int insertIfAbsent(UsageEvent usage) {
        return jdbc.sql("""
                INSERT INTO usage_event (rental_id, usage_type, station_id, occurred_at)
                VALUES (:rentalId, :type, :stationId, :occurredAt)
                ON CONFLICT (rental_id, usage_type) DO NOTHING
                """)
                .param("rentalId", usage.rentalId())
                .param("type", usage.type().name())
                .param("stationId", usage.stationId())
                .param("occurredAt", usage.occurredAt())
                .update();
    }

    public int deleteBefore(OffsetDateTime time) {
        return jdbc.sql("DELETE FROM usage_event WHERE occurred_at < :time")
                .param("time", time)
                .update();
    }
}
