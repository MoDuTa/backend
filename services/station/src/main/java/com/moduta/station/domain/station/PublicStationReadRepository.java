package com.moduta.station.domain.station;

import java.math.BigDecimal;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-STN-01 시민 지도에서 대여소 찾기. 지도와 검색은 관내 운영·일시 중지 지점만 대상으로 한다. */
@Repository
@RequiredArgsConstructor
public class PublicStationReadRepository {
    private final JdbcClient jdbc;

    public record Region(String tenantId, @Nullable String tenantName, String tenantGuide, boolean hasReturnStation) {}

    public record Point(
            String stationId, String stationName, String status, BigDecimal latitude, BigDecimal longitude) {
        public boolean isReturnAllowed() {
            return "OPERATING".equals(status);
        }
    }

    public record Cluster(BigDecimal latitude, BigDecimal longitude, int stationCount) {}

    /** 화면 범위·검색어와 무관하게 전체 관할에서 반납처를 확인한다. */
    public Region region(String tenantId, String tenantGuide) {
        return jdbc.sql("""
                SELECT :id AS tenant_id, :guide AS tenant_guide,
                       (SELECT region_name FROM tenant_snapshot WHERE singleton_key = 1) AS tenant_name,
                       EXISTS (
                           SELECT 1 FROM station s JOIN beacon b ON b.station_id = s.station_id
                            WHERE s.status = 'OPERATING' AND b.removed_at IS NULL
                       ) AS has_return_station
                """)
                .param("id", tenantId)
                .param("guide", tenantGuide)
                .query(Region.class)
                .single();
    }

    public List<Point> search(String query, int limit) {
        return jdbc.sql("""
                SELECT station_id, station_name, status, latitude, longitude
                  FROM station
                 WHERE status IN ('OPERATING', 'PAUSED') AND strpos(station_name, :query) > 0
                 ORDER BY station_id LIMIT :limit
                """)
                .param("query", query)
                .param("limit", limit)
                .query(Point.class)
                .list();
    }

    private static final String IN_VIEW = """
              FROM station
             WHERE status IN ('OPERATING', 'PAUSED')
               AND latitude BETWEEN :south AND :north AND longitude BETWEEN :west AND :east
            """;

    public List<Point> points(BigDecimal south, BigDecimal west, BigDecimal north, BigDecimal east, int limit) {
        return jdbc.sql("SELECT station_id, station_name, status, latitude, longitude " + IN_VIEW
                        + " ORDER BY station_id LIMIT :limit")
                .param("south", south)
                .param("west", west)
                .param("north", north)
                .param("east", east)
                .param("limit", limit)
                .query(Point.class)
                .list();
    }

    /** 음수가 아닌 상대 좌표를 정수 나눗셈한다. 북동쪽 끝 경계의 몫 20만 마지막 칸 19에 넣는다. */
    public List<Cluster> clusters(BigDecimal south, BigDecimal west, BigDecimal north, BigDecimal east) {
        return jdbc.sql("""
                SELECT avg(latitude) AS latitude, avg(longitude) AS longitude, count(*) AS station_count
                """ + IN_VIEW + """
                 GROUP BY least(19, div((latitude - :south) * 20, :north - :south)),
                          least(19, div((longitude - :west) * 20, :east - :west))
                 ORDER BY avg(latitude), avg(longitude)
                """)
                .param("south", south)
                .param("west", west)
                .param("north", north)
                .param("east", east)
                .query(Cluster.class)
                .list();
    }
}
