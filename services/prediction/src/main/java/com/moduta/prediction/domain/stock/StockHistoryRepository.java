package com.moduta.prediction.domain.stock;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 재고 기록(ERD 3.5). */
@Repository
@RequiredArgsConstructor
public class StockHistoryRepository {

    private final JdbcClient jdbc;

    /** 같은 차수는 한 번만 남긴다. 다시 보낸 것이고 수량이 다를 때만 받은 수량으로 고친다. */
    public int save(StockChange change) {
        return jdbc.sql("""
                INSERT INTO stock_history (station_id, stock_seq, stock_count, changed_at)
                VALUES (:stationId, :stockSeq, :stockCount, :changedAt)
                ON CONFLICT (station_id, stock_seq) DO UPDATE SET stock_count = EXCLUDED.stock_count
                WHERE :isResend AND stock_history.stock_count <> EXCLUDED.stock_count
                """)
                .param("stationId", change.stationId())
                .param("stockSeq", change.stockSeq())
                .param("stockCount", change.stockCount())
                .param("changedAt", change.changedAt())
                .param("isResend", change.isResend())
                .update();
    }

    /**
     * 대여소마다 {@code time} 전의 마지막 한 건은 남긴다. 오래 바뀌지 않던 대여소가 방금 바뀌었어도, 바뀌기 전에 끝난 구간의 재고를 찾을 수 있어야
     * 한다(R-PRD-07, D-PRD-38).
     */
    public int deleteBefore(OffsetDateTime time) {
        return jdbc.sql("""
                DELETE FROM stock_history old
                USING (SELECT station_id, max(stock_seq) AS stock_seq FROM stock_history
                       WHERE changed_at < :time GROUP BY station_id) last
                WHERE old.station_id = last.station_id AND old.stock_seq < last.stock_seq AND old.changed_at < :time
                """).param("time", time).update();
    }
}
