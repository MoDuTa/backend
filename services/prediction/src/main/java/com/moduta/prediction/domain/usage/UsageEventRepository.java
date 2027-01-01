package com.moduta.prediction.domain.usage;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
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

    /** {@code until} 직전 10분·30분·60분에 일어난 대여와 반납을 대여소마다 센다. 한 건도 없는 대여소는 들어 있지 않다. */
    public Map<String, UsageCounts> countRecent(OffsetDateTime until) {
        return jdbc
                .sql("""
                SELECT station_id,
                       count(*) FILTER (WHERE usage_type = 'RENT' AND occurred_at >= :from10) AS rent10,
                       count(*) FILTER (WHERE usage_type = 'RENT' AND occurred_at >= :from30) AS rent30,
                       count(*) FILTER (WHERE usage_type = 'RENT') AS rent60,
                       count(*) FILTER (WHERE usage_type = 'RETURN' AND occurred_at >= :from10) AS return10,
                       count(*) FILTER (WHERE usage_type = 'RETURN' AND occurred_at >= :from30) AS return30,
                       count(*) FILTER (WHERE usage_type = 'RETURN') AS return60
                FROM usage_event
                WHERE occurred_at >= :from60 AND occurred_at < :until
                GROUP BY station_id
                """)
                .param("from10", until.minusMinutes(10))
                .param("from30", until.minusMinutes(30))
                .param("from60", until.minusMinutes(60))
                .param("until", until)
                .query((rs, row) -> new UsageCounts(
                        rs.getString("station_id"),
                        List.of(rs.getInt("rent10"), rs.getInt("rent30"), rs.getInt("rent60")),
                        List.of(rs.getInt("return10"), rs.getInt("return30"), rs.getInt("return60"))))
                .list()
                .stream()
                .collect(Collectors.toMap(UsageCounts::stationId, Function.identity()));
    }

    public int deleteBefore(OffsetDateTime time) {
        return jdbc.sql("DELETE FROM usage_event WHERE occurred_at < :time")
                .param("time", time)
                .update();
    }
}
