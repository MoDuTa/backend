package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;
import java.util.List;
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
}
