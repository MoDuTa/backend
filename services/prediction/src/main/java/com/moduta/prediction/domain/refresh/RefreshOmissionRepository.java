package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 입력과 응답에서 뺀 대여소와 센터(ERD 3.10). */
@Repository
@RequiredArgsConstructor
public class RefreshOmissionRepository {

    private final JdbcClient jdbc;

    /** 세 요청이 함께 쓰는 입력을 만들 때 뺀 것 */
    public void saveInput(OffsetDateTime baseAt, Collection<Omission> omissions) {
        save(baseAt, "INPUT", null, omissions);
    }

    /** 한 API의 응답을 검증할 때 뺀 것 */
    public void saveResponse(OffsetDateTime baseAt, ApiType api, Collection<Omission> omissions) {
        save(baseAt, "RESPONSE", api, omissions);
    }

    /**
     * 직전 전체 계획 회차에 계획을 받지 못한 센터. 다음 2시간 경계까지는 계획이 없어도 전체 계획을 다시 요청하지 않는다(D-PRD-34).
     */
    public Set<String> findCentersWithoutPlan() {
        return jdbc.sql("""
                SELECT center_id FROM refresh_omission
                WHERE api_type = 'TRUCK' AND reason IN ('NO_STANDARD', 'BAD_PLAN')
                  AND base_at = (SELECT max(base_at) FROM refresh_call
                                 WHERE api_type = 'TRUCK' AND request_type = 'FULL_PLAN'
                                   AND standard_station_count > 0)
                """).query(String.class).list().stream().collect(Collectors.toUnmodifiableSet());
    }

    /**
     * 직전 전체 계획 회차에 보류됐거나 누락된 대여소. 요청했는데 재고 기준을 받지 못한 대여소는 모두 여기에 든다. 다음 2시간 경계까지는 이 대여소 때문에 전체 계획을 다시
     * 요청하지 않는다(D-PRD-34).
     */
    public Set<String> findStationsWithoutStandard() {
        return jdbc.sql("""
                WITH last_plan AS (
                    SELECT max(base_at) AS base_at FROM refresh_call
                    WHERE api_type = 'TRUCK' AND request_type = 'FULL_PLAN' AND standard_station_count > 0)
                SELECT h.station_id FROM refresh_hold h JOIN last_plan p ON p.base_at = h.base_at
                WHERE h.api_type = 'TRUCK'
                UNION
                SELECT o.station_id FROM refresh_omission o JOIN last_plan p ON p.base_at = o.base_at
                WHERE o.api_type = 'TRUCK' AND o.station_id IS NOT NULL
                """).query(String.class).list().stream().collect(Collectors.toUnmodifiableSet());
    }

    private void save(OffsetDateTime baseAt, String stage, @Nullable ApiType api, Collection<Omission> omissions) {
        if (omissions.isEmpty()) {
            return;
        }
        jdbc.sql("""
                INSERT INTO refresh_omission (base_at, stage, api_type, reason, center_id, station_id)
                SELECT :baseAt, :stage, CAST(:api AS varchar), reason, center_id, station_id
                FROM unnest(CAST(:reasons AS varchar[]), CAST(:centerIds AS varchar[]), CAST(:stationIds AS varchar[]))
                    AS o(reason, center_id, station_id)
                """)
                .param("baseAt", baseAt)
                .param("stage", stage)
                .param("api", api == null ? null : api.name())
                .param(
                        "reasons",
                        omissions.stream().map(row -> row.reason().name()).toArray(String[]::new))
                .param("centerIds", omissions.stream().map(Omission::centerId).toArray(String[]::new))
                .param("stationIds", omissions.stream().map(Omission::stationId).toArray(String[]::new))
                .update();
    }

    /** 한 호출에서 뺀 대여소의 사유. 담당 센터를 몰라 세 요청에서 모두 뺀 것도 들어 있다. */
    public Map<String, String> findStationReasons(OffsetDateTime baseAt, ApiType api, Collection<String> stationIds) {
        Map<String, String> reasons = new HashMap<>();
        jdbc.sql("""
                SELECT station_id, reason FROM refresh_omission
                WHERE base_at = :baseAt AND (api_type = :api OR (api_type IS NULL AND reason = 'NO_CENTER'))
                  AND station_id = ANY (CAST(:stationIds AS varchar[]))
                """)
                .param("baseAt", baseAt)
                .param("api", api.name())
                .param("stationIds", stationIds.toArray(String[]::new))
                .query(rs -> {
                    reasons.put(rs.getString("station_id"), rs.getString("reason"));
                });
        return reasons;
    }

    /** 한 호출에서 통째로 버린 센터의 사유. 운행 현황이 없었던 것(NO_OPS·STALE_OPS)은 버린 것이 아니라 들어 있지 않다. */
    public Map<String, String> findCenterReasons(OffsetDateTime baseAt, ApiType api) {
        Map<String, String> reasons = new HashMap<>();
        jdbc.sql("""
                SELECT center_id, reason FROM refresh_omission
                WHERE base_at = :baseAt AND api_type = :api AND station_id IS NULL
                """).param("baseAt", baseAt).param("api", api.name()).query(rs -> {
            reasons.put(rs.getString("center_id"), rs.getString("reason"));
        });
        return reasons;
    }
}
