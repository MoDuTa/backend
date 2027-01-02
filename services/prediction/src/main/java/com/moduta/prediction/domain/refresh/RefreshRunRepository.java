package com.moduta.prediction.domain.refresh;

import com.moduta.prediction.domain.QueryPeriod;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 갱신 기록(ERD 3.9). 지우면 그 회차의 현황, 계획, 목표, 정책, 예측값, 오차가 함께 지워진다. */
@Repository
@RequiredArgsConstructor
public class RefreshRunRepository {

    private final JdbcClient jdbc;

    /** 회차를 잡는다. 0이면 다른 pod가 이미 잡았다. */
    public int insertIfAbsent(OffsetDateTime baseAt, OffsetDateTime startedAt) {
        return jdbc.sql("""
                INSERT INTO refresh_run (base_at, started_at) VALUES (:baseAt, :startedAt)
                ON CONFLICT (base_at) DO NOTHING
                """)
                .param("baseAt", baseAt)
                .param("startedAt", startedAt)
                .update();
    }

    /** 지자체 상태가 대상이 아니라 건너뛴 회차로 남긴다. 0이면 다른 pod가 이미 남겼다. */
    public int insertSkippedIfAbsent(OffsetDateTime baseAt, OffsetDateTime startedAt) {
        return jdbc.sql("""
                INSERT INTO refresh_run (base_at, started_at, status, reason, finished_at)
                VALUES (:baseAt, :startedAt, 'SKIPPED', 'TENANT_NOT_TARGET', :startedAt)
                ON CONFLICT (base_at) DO NOTHING
                """)
                .param("baseAt", baseAt)
                .param("startedAt", startedAt)
                .update();
    }

    /** 끝나지 않은 앞 회차. 이른 것부터 */
    public List<OffsetDateTime> findRunningBefore(OffsetDateTime baseAt) {
        return jdbc.sql(
                        "SELECT base_at FROM refresh_run WHERE status = 'RUNNING' AND base_at < :baseAt ORDER BY base_at")
                .param("baseAt", baseAt)
                .query(OffsetDateTime.class)
                .list();
    }

    /** 요청을 만든 입력의 시각과 건수를 남긴다. */
    public void saveInput(
            OffsetDateTime baseAt,
            OffsetDateTime snapshotAt,
            int inputStationCount,
            int omittedStationCount,
            int noOpsCenterCount,
            boolean isUsageLagged) {
        jdbc.sql("""
                UPDATE refresh_run
                SET snapshot_at = :snapshotAt, input_station_count = :inputStationCount,
                    omitted_station_count = :omittedStationCount, no_ops_center_count = :noOpsCenterCount,
                    is_usage_lagged = :isUsageLagged
                WHERE base_at = :baseAt
                """)
                .param("snapshotAt", snapshotAt)
                .param("inputStationCount", inputStationCount)
                .param("omittedStationCount", omittedStationCount)
                .param("noOpsCenterCount", noOpsCenterCount)
                .param("isUsageLagged", isUsageLagged)
                .param("baseAt", baseAt)
                .update();
    }

    /** 세 호출이 모두 끝났으면 회차를 닫는다. 마지막 호출을 끝낸 쪽만 1을 받는다. */
    public int finishIfCallsDone(OffsetDateTime baseAt, OffsetDateTime finishedAt) {
        return jdbc.sql("""
                UPDATE refresh_run SET status = 'FINISHED', finished_at = :finishedAt
                WHERE base_at = :baseAt AND status = 'RUNNING'
                  AND NOT EXISTS (SELECT 1 FROM refresh_call WHERE base_at = :baseAt AND status = 'RUNNING')
                """)
                .param("finishedAt", finishedAt)
                .param("baseAt", baseAt)
                .update();
    }

    /** 예측 기준 시각이 {@code time}보다 앞선 회차. 센터의 지금 계획이나 트럭 목표가 나온 회차는 뺀다. */
    public List<OffsetDateTime> findUnusedBefore(OffsetDateTime time) {
        return jdbc.sql("""
                SELECT r.base_at FROM refresh_run r
                WHERE r.base_at < :time
                  AND NOT EXISTS (SELECT 1 FROM center_plan_state s
                                  JOIN relocation_plan p ON p.center_id = s.center_id AND p.plan_id = s.plan_id
                                  WHERE p.base_at = r.base_at)
                  AND NOT EXISTS (SELECT 1 FROM center_plan_state s WHERE s.target_base_at = r.base_at)
                ORDER BY r.base_at
                """).param("time", time).query(OffsetDateTime.class).list();
    }

    /**
     * 조회 기간의 회차를 최근 것부터 나눠 읽는다.
     *
     * @param bundleVersion 있으면 이 묶음 버전으로 부른 호출이 있는 회차만(D-PRD-29)
     * @param before 앞쪽 마지막 회차. 첫 쪽이면 null
     */
    public List<RefreshRun> findPage(
            QueryPeriod period, @Nullable String bundleVersion, @Nullable OffsetDateTime before, int limit) {
        Map<String, Object> params = new HashMap<>();
        params.put("from", period.from());
        params.put("until", before == null ? period.to() : before);
        params.put("limit", limit);
        String byBundle = "";
        if (bundleVersion != null) {
            params.put("bundleVersion", bundleVersion);
            byBundle = """
                    AND EXISTS (SELECT 1 FROM refresh_call c
                                WHERE c.base_at = r.base_at AND c.bundle_version = :bundleVersion)
                    """;
        }
        return jdbc.sql("""
                SELECT r.base_at, r.status, r.reason, r.input_station_count, r.omitted_station_count,
                       r.no_ops_center_count, r.is_usage_lagged, r.started_at, r.finished_at
                FROM refresh_run r
                WHERE r.base_at >= :from AND r.base_at < :until
                """ + byBundle + " ORDER BY r.base_at DESC LIMIT :limit")
                .params(params)
                .query((rs, row) -> new RefreshRun(
                        rs.getObject("base_at", OffsetDateTime.class),
                        rs.getString("status"),
                        rs.getString("reason"),
                        rs.getInt("input_station_count"),
                        rs.getInt("omitted_station_count"),
                        rs.getInt("no_ops_center_count"),
                        rs.getBoolean("is_usage_lagged"),
                        rs.getObject("started_at", OffsetDateTime.class),
                        rs.getObject("finished_at", OffsetDateTime.class)))
                .list();
    }

    public int delete(OffsetDateTime baseAt) {
        return jdbc.sql("DELETE FROM refresh_run WHERE base_at = :baseAt")
                .param("baseAt", baseAt)
                .update();
    }
}
