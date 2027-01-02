package com.moduta.prediction.domain.stock;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 대여소마다 최신 재고 한 행(ERD 3.4). */
@Repository
@RequiredArgsConstructor
public class StationStockRepository {

    private final JdbcClient jdbc;

    /** 차수가 더 클 때 바꾼다. 다시 보낸 것은 같은 차수라도 수량이 다르면 바꾼다. */
    public int upsertIfNewer(StockChange change) {
        return jdbc.sql("""
                INSERT INTO station_stock (station_id, stock_seq, stock_count, changed_at)
                VALUES (:stationId, :stockSeq, :stockCount, :changedAt)
                ON CONFLICT (station_id) DO UPDATE
                SET stock_seq = EXCLUDED.stock_seq, stock_count = EXCLUDED.stock_count,
                    changed_at = EXCLUDED.changed_at
                WHERE station_stock.stock_seq < EXCLUDED.stock_seq
                   OR (:isResend AND station_stock.stock_seq = EXCLUDED.stock_seq
                       AND station_stock.stock_count <> EXCLUDED.stock_count)
                """)
                .param("stationId", change.stationId())
                .param("stockSeq", change.stockSeq())
                .param("stockCount", change.stockCount())
                .param("changedAt", change.changedAt())
                .param("isResend", change.isResend())
                .update();
    }

    /**
     * 대여소마다 {@code time} 전까지 마지막으로 바뀐 재고. 그런 기록이 없는 대여소는 들어 있지 않다.
     *
     * <p>최신 값이 {@code time} 뒤에 바뀐 대여소만 재고 기록에서 찾는다.
     */
    public Map<String, Integer> findCountsBefore(OffsetDateTime time) {
        Map<String, Integer> counts = new HashMap<>();
        jdbc.sql("""
                SELECT s.station_id,
                       CASE WHEN s.changed_at < :time THEN s.stock_count
                            ELSE (SELECT h.stock_count FROM stock_history h
                                  WHERE h.station_id = s.station_id AND h.changed_at < :time
                                  ORDER BY h.stock_seq DESC LIMIT 1) END AS stock_count
                FROM station_stock s
                """).param("time", time).query(rs -> {
            Integer count = rs.getObject("stock_count", Integer.class);
            if (count != null) {
                counts.put(rs.getString("station_id"), count);
            }
        });
        return counts;
    }

    /** 대여소의 최신 재고. 재고 기록이 없는 대여소는 들어 있지 않다. */
    public Map<String, StationStock> findLatest(Collection<String> stationIds) {
        Map<String, StationStock> stocks = new HashMap<>();
        jdbc.sql("""
                SELECT station_id, stock_count, changed_at FROM station_stock
                WHERE station_id = ANY (CAST(:stationIds AS varchar[]))
                """).param("stationIds", stationIds.toArray(String[]::new)).query(rs -> {
            stocks.put(
                    rs.getString("station_id"),
                    new StationStock(rs.getInt("stock_count"), rs.getObject("changed_at", OffsetDateTime.class)));
        });
        return stocks;
    }
}
