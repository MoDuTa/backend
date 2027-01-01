package com.moduta.rental.regional.domain.station;

import java.time.OffsetDateTime;
import java.util.List;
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

    /**
     * 뺄 자전거가 없으면 바꾸지 않고 비워 돌려준다. 어긋난 수량은 다시 세기(F-RNT-30)가 맞춘다.
     *
     * <p>먼저 잠그지 않으면, 다시 세기가 0대를 바로잡는 중일 때 기다리지 않고 0대로 보고 지나가 나간 자전거가 재고에 남는다. 잠글 행이 없으면
     * 0대로 만들어 잠근다.
     */
    public Optional<StationStock> decreaseIfAvailable(String stationId, OffsetDateTime now) {
        if (!lock(stationId)) {
            createIfMissing(stationId, now);
            // 그사이 다시 세기가 먼저 만들었으면 아직 잠그지 못했다
            lock(stationId);
        }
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

    /**
     * 다른 트랜잭션이 이 대여소의 수량과 차수를 바꾸지 못하게 한다.
     *
     * @return 재고 행이 없어 잠그지 못했으면 {@code false}
     */
    public boolean lock(String stationId) {
        return jdbc.sql("SELECT station_id FROM station_stock WHERE station_id = :stationId FOR UPDATE")
                .param("stationId", stationId)
                .query(String.class)
                .optional()
                .isPresent();
    }

    private void createIfMissing(String stationId, OffsetDateTime now) {
        jdbc.sql("""
                INSERT INTO station_stock (station_id, available_count, stock_seq, changed_at)
                VALUES (:stationId, 0, 0, :now)
                ON CONFLICT (station_id) DO NOTHING
                """).param("stationId", stationId).param("now", now).update();
    }

    /** 재고 행이 없는 대여소를 0대, 차수 0으로 만든다. 두 pod가 함께 넣어도 서로 기다리지 않게 번호 순으로 넣는다. */
    public void createMissing(OffsetDateTime now) {
        jdbc.sql("""
                INSERT INTO station_stock (station_id, available_count, stock_seq, changed_at)
                SELECT c.station_id, 0, 0, :now FROM station_copy c
                WHERE c.status <> 'CLOSED'
                  AND NOT EXISTS (SELECT 1 FROM station_stock s WHERE s.station_id = c.station_id)
                ORDER BY c.station_id
                ON CONFLICT (station_id) DO NOTHING
                """).param("now", now).update();
    }

    /** 폐쇄되지 않은 대여소. 거치가 먼저 와서 대여소 사본이 아직 없는 대여소도 들어 있다. */
    public List<String> findNotClosed() {
        return jdbc.sql("""
                SELECT s.station_id FROM station_stock s
                WHERE NOT EXISTS (SELECT 1 FROM station_copy c
                                  WHERE c.station_id = s.station_id AND c.status = 'CLOSED')
                ORDER BY s.station_id
                """).query(String.class).list();
    }

    /**
     * 다시 센 시각을 남기고 저장된 재고를 돌려준다.
     *
     * @param before 마지막으로 다시 센 시각이 이보다 앞일 때만 남긴다
     * @return 다른 pod가 방금 다시 셌으면 비어 있다
     */
    public Optional<StationStock> markRecounted(String stationId, OffsetDateTime now, OffsetDateTime before) {
        return jdbc.sql("""
                UPDATE station_stock SET recounted_at = :now
                WHERE station_id = :stationId AND (recounted_at IS NULL OR recounted_at < :before)
                RETURNING available_count, stock_seq, changed_at
                """)
                .param("stationId", stationId)
                .param("now", now)
                .param("before", before)
                .query((rs, row) -> new StationStock(
                        stationId,
                        rs.getInt("available_count"),
                        rs.getLong("stock_seq"),
                        rs.getObject("changed_at", OffsetDateTime.class)))
                .optional();
    }

    /**
     * 지금 빌릴 수 있는 자전거를 직접 센다(D-RNT-70).
     *
     * <p>{@link #lock}을 얻은 다음 문장으로 불러야 기다리는 동안 커밋된 변경까지 센다. 자전거를 바꾸는 기능은 자전거를 먼저 잠그고 재고를 바꾸므로 여기서는 자전거를
     * 잠그지 않는다.
     */
    public int countRentable(String stationId) {
        return jdbc.sql("""
                SELECT count(*) FROM bike_usage u JOIN bike_copy b ON b.bike_no = u.bike_no
                WHERE u.usage_status = 'IDLE' AND u.current_station_id = :stationId
                  AND b.operation_status = 'ACTIVE' AND b.current_public_key IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM usage_restriction r
                                  WHERE r.bike_no = u.bike_no AND r.status = 'ACTIVE' AND r.applied_seq < r.set_seq)
                """).param("stationId", stationId).query(Integer.class).single();
    }

    /** 저장된 수량을 다시 센 값으로 바로잡는다. */
    public StationStock correct(String stationId, int availableCount, OffsetDateTime now) {
        return jdbc.sql("""
                UPDATE station_stock
                SET available_count = :availableCount, stock_seq = stock_seq + 1, changed_at = :now
                WHERE station_id = :stationId
                RETURNING stock_seq
                """)
                .param("stationId", stationId)
                .param("availableCount", availableCount)
                .param("now", now)
                .query((rs, row) -> new StationStock(stationId, availableCount, rs.getLong("stock_seq"), now))
                .single();
    }
}
