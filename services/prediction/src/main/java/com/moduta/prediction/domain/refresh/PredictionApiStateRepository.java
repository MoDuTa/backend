package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** API마다 한 행인 예측 상태와 정책 순번(ERD 3.22). */
@Repository
@RequiredArgsConstructor
public class PredictionApiStateRepository {

    private final JdbcClient jdbc;

    public void insertAbsent() {
        jdbc.sql("""
                INSERT INTO prediction_api_state (api_type) VALUES ('FORECAST'), ('MILEAGE'), ('TRUCK')
                ON CONFLICT (api_type) DO NOTHING
                """).update();
    }

    /** 정책 순번을 1 올려 발급한다. */
    public long nextPolicySeq(ApiType api) {
        return jdbc.sql("""
                UPDATE prediction_api_state SET last_policy_seq = last_policy_seq + 1
                WHERE api_type = :api RETURNING last_policy_seq
                """).param("api", api.name()).query(Long.class).single();
    }

    /** 호출이 성공했을 때의 상태. 중단이었으면 복구 경보를 보낸다. */
    public StateChange succeed(ApiType api, OffsetDateTime baseAt, OffsetDateTime now) {
        RefreshStatus before = lockStatus(api);
        boolean isRecovered = update("""
                UPDATE prediction_api_state SET refresh_status = 'FRESH', status_changed_at = :now
                WHERE api_type = :api AND refresh_status = 'STOPPED' AND last_success_base_at < :baseAt
                """, api, baseAt, now) == 1;
        update("""
                UPDATE prediction_api_state
                SET refresh_status = 'FRESH', last_success_base_at = :baseAt,
                    status_changed_at = CASE WHEN refresh_status = 'FRESH' THEN status_changed_at ELSE :now END
                WHERE api_type = :api AND (last_success_base_at IS NULL OR last_success_base_at < :baseAt)
                """, api, baseAt, now);
        return change(api, before, isRecovered ? CallAlert.RECOVERED : null);
    }

    /**
     * 호출이 실패했을 때의 상태. 부르기 전에 호출을 실패로 바꿔 두어야 이번 실패도 첫 실패로 센다.
     *
     * @param stopLimit 마지막 성공이나 첫 실패가 이 시각이거나 그 전이면 갱신 중단 기준이 지난 것이다
     */
    public StateChange fail(ApiType api, OffsetDateTime baseAt, OffsetDateTime stopLimit, OffsetDateTime now) {
        RefreshStatus before = lockStatus(api);
        update("""
                UPDATE prediction_api_state SET refresh_status = 'DELAYED', status_changed_at = :now
                WHERE api_type = :api AND refresh_status = 'FRESH' AND last_success_base_at < :baseAt
                """, api, baseAt, now);
        boolean isStopped = update("""
                UPDATE prediction_api_state SET refresh_status = 'STOPPED', status_changed_at = :now
                WHERE api_type = :api AND refresh_status = 'DELAYED' AND last_success_base_at <= :baseAt
                """, api, stopLimit, now) == 1;
        boolean isFirstFailed = update("""
                UPDATE prediction_api_state SET first_fail_alerted_at = :now
                WHERE api_type = :api AND refresh_status IS NULL AND first_fail_alerted_at IS NULL
                  AND (SELECT min(base_at) FROM refresh_call WHERE api_type = :api AND status = 'FAILED') <= :baseAt
                """, api, stopLimit, now) == 1;
        return change(api, before, isStopped ? CallAlert.STOPPED : isFirstFailed ? CallAlert.FIRST_FAILED : null);
    }

    private int update(String sql, ApiType api, OffsetDateTime baseAt, OffsetDateTime now) {
        return jdbc.sql(sql)
                .param("api", api.name())
                .param("baseAt", baseAt)
                .param("now", now)
                .update();
    }

    private StateChange change(ApiType api, @Nullable RefreshStatus before, @Nullable CallAlert alert) {
        RefreshStatus after = findStatus(api, "").orElse(null);
        return new StateChange(after, after != before, alert);
    }

    private @Nullable RefreshStatus lockStatus(ApiType api) {
        return findStatus(api, " FOR UPDATE").orElse(null);
    }

    private Optional<RefreshStatus> findStatus(ApiType api, String lock) {
        return jdbc.sql("SELECT refresh_status FROM prediction_api_state WHERE api_type = :api" + lock)
                .param("api", api.name())
                .query(String.class)
                .optional()
                .map(RefreshStatus::valueOf);
    }
}
