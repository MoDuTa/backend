package com.moduta.station.domain.station;

import java.math.BigDecimal;
import java.sql.Savepoint;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STN-02 관리자 대여소 조회와 정보·운영 상태 변경. 자기 지역에 저장한 지점과 재고 사본만 읽는다. */
@Repository
@RequiredArgsConstructor
@Slf4j
public class AdminStationReadRepository {
    private final JdbcClient jdbc;
    private final JdbcTemplate template;

    public record Summary(
            String stationId, String stationName, String status, BigDecimal latitude, BigDecimal longitude) {}

    public record Detail(
            String stationId,
            String stationName,
            String status,
            BigDecimal latitude,
            BigDecimal longitude,
            String address,
            int rackCount,
            @Nullable String operatingHours,
            @Nullable String closedDays,
            String districtCode,
            String adminDongCode,
            long stationVersion) {}

    public record Inventory(
            String stationId,
            int availableCount,
            @Nullable Long stockRevision,
            @Nullable OffsetDateTime stockChangedAt,
            OffsetDateTime appliedAt,
            boolean delayed) {}

    public List<Summary> list(@Nullable String status, @Nullable String after, int limit) {
        return jdbc.sql("""
                SELECT station_id, station_name, status, latitude, longitude
                  FROM station
                 WHERE station_id > :after
                   AND (CAST(:status AS varchar) IS NULL OR status = :status)
                 ORDER BY station_id
                 LIMIT :limit
                """)
                .param("after", after == null ? "" : after)
                .param("status", status)
                .param("limit", limit)
                .query(Summary.class)
                .list();
    }

    public Optional<Detail> find(String stationId) {
        return jdbc.sql("""
                SELECT station_id, station_name, status, latitude, longitude, address, rack_count,
                       operating_hours, closed_days, district_code, admin_dong_code, station_version
                  FROM station WHERE station_id = :id
                """).param("id", stationId).query(Detail.class).optional();
    }

    public Map<String, Inventory> inventories(List<String> stationIds) {
        if (stationIds.isEmpty()) {
            return Map.of();
        }
        // E3. PostgreSQL의 재고 조회 오류가 앞선 대여소 변경까지 되돌리지 않게 이 조회만 복구한다.
        Map<String, Inventory> copies = template.execute((ConnectionCallback<Map<String, Inventory>>) connection -> {
            Savepoint beforeInventory = connection.setSavepoint();
            try {
                return jdbc.sql("""
                        SELECT station_id, available_count, stock_revision, stock_changed_at, applied_at,
                               (conflict_revision IS NOT NULL OR required_revision IS NOT NULL) AS delayed
                          FROM station_inventory
                         WHERE station_id IN (:ids)
                        """).param("ids", stationIds).query(Inventory.class).list().stream()
                        .collect(Collectors.toMap(Inventory::stationId, Function.identity()));
            } catch (DataAccessException failure) {
                connection.rollback(beforeInventory);
                log.warn("대여소 재고 사본 조회 실패. {}개 지점의 재고 표시를 생략합니다.", stationIds.size(), failure);
                return Map.of();
            } finally {
                connection.releaseSavepoint(beforeInventory);
            }
        });
        return java.util.Objects.requireNonNull(copies);
    }
}
