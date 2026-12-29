package com.moduta.prediction.domain.stock;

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
}
