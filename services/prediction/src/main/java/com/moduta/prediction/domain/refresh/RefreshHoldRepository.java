package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** AI가 결과를 보류한 대여소(ERD 3.24). */
@Repository
@RequiredArgsConstructor
public class RefreshHoldRepository {

    private final JdbcClient jdbc;

    public void save(OffsetDateTime baseAt, ApiType api, List<StationHold> holds) {
        if (holds.isEmpty()) {
            return;
        }
        jdbc.sql("""
                INSERT INTO refresh_hold (base_at, api_type, station_id, reason)
                SELECT :baseAt, :api, station_id, reason
                FROM unnest(CAST(:stationIds AS varchar[]), CAST(:reasons AS varchar[])) AS h(station_id, reason)
                """)
                .param("baseAt", baseAt)
                .param("api", api.name())
                .param("stationIds", holds.stream().map(StationHold::stationId).toArray(String[]::new))
                .param("reasons", holds.stream().map(StationHold::reason).toArray(String[]::new))
                .update();
    }

    /** 한 호출에서 보류된 대여소의 사유 */
    public Map<String, String> findReasons(OffsetDateTime baseAt, ApiType api, Collection<String> stationIds) {
        Map<String, String> reasons = new HashMap<>();
        jdbc.sql("""
                SELECT station_id, reason FROM refresh_hold
                WHERE base_at = :baseAt AND api_type = :api AND station_id = ANY (CAST(:stationIds AS varchar[]))
                """)
                .param("baseAt", baseAt)
                .param("api", api.name())
                .param("stationIds", stationIds.toArray(String[]::new))
                .query(rs -> {
                    reasons.put(rs.getString("station_id"), rs.getString("reason"));
                });
        return reasons;
    }
}
