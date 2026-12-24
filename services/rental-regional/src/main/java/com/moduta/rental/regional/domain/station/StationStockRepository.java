package com.moduta.rental.regional.domain.station;

import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여소별 재고(ERD 3.24). 수량을 바꿀 때마다 차수를 하나 올린다. */
@Repository
@RequiredArgsConstructor
public class StationStockRepository {

    private final JdbcClient jdbc;

    public StationStock increase(String stationId, OffsetDateTime now) {
        return jdbc.sql("""
                INSERT INTO station_stock (station_id, available_count, stock_seq, changed_at)
                VALUES (:stationId, 1, 1, :now)
                ON CONFLICT (station_id) DO UPDATE
                SET available_count = station_stock.available_count + 1, stock_seq = station_stock.stock_seq + 1,
                    changed_at = EXCLUDED.changed_at
                RETURNING available_count, stock_seq
                """)
                .param("stationId", stationId)
                .param("now", now)
                .query((rs, row) ->
                        new StationStock(stationId, rs.getInt("available_count"), rs.getLong("stock_seq"), now))
                .single();
    }

    /** 뺄 자전거가 없으면 바꾸지 않고 비워 돌려준다. 어긋난 수량은 다시 세기(F-RNT-30)가 맞춘다. */
    public Optional<StationStock> decreaseIfAvailable(String stationId, OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE station_stock
                SET available_count = available_count - 1, stock_seq = stock_seq + 1, changed_at = :now
                WHERE station_id = :stationId AND available_count > 0
                RETURNING available_count, stock_seq
                """)
                .param("stationId", stationId)
                .param("now", now)
                .query((rs, row) ->
                        new StationStock(stationId, rs.getInt("available_count"), rs.getLong("stock_seq"), now))
                .optional();
    }
}
