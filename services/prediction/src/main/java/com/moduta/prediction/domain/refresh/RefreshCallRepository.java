package com.moduta.prediction.domain.refresh;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 회차마다 API 셋의 호출 기록(ERD 3.23). 결과는 '진행 중'인 줄을 끝낸 쪽만 저장한다(D-PRD-18). */
@Repository
@RequiredArgsConstructor
public class RefreshCallRepository {

    private final JdbcClient jdbc;

    /** 세 호출을 진행 중으로 넣는다. */
    public void insertRunning(OffsetDateTime baseAt) {
        for (ApiType api : ApiType.values()) {
            jdbc.sql("INSERT INTO refresh_call (base_at, api_type) VALUES (:baseAt, :api)")
                    .param("baseAt", baseAt)
                    .param("api", api.name())
                    .update();
        }
    }

    public List<ApiType> findRunning(OffsetDateTime baseAt) {
        return jdbc
                .sql("SELECT api_type FROM refresh_call WHERE base_at = :baseAt AND status = 'RUNNING'")
                .param("baseAt", baseAt)
                .query(String.class)
                .list()
                .stream()
                .map(ApiType::valueOf)
                .sorted()
                .toList();
    }

    /** 요청 번호를 남긴다. 0이면 다음 회차가 이미 닫았다. */
    public int assignRequestIfRunning(
            OffsetDateTime baseAt,
            ApiType api,
            String requestId,
            long policySeq,
            String bundleVersion,
            @Nullable RequestType requestType) {
        return jdbc.sql("""
                UPDATE refresh_call
                SET request_id = :requestId, policy_seq = :policySeq, bundle_version = :bundleVersion,
                    request_type = :requestType
                WHERE base_at = :baseAt AND api_type = :api AND status = 'RUNNING'
                """)
                .param("requestId", requestId)
                .param("policySeq", policySeq)
                .param("bundleVersion", bundleVersion)
                .param("requestType", requestType == null ? null : requestType.name())
                .param("baseAt", baseAt)
                .param("api", api.name())
                .update();
    }

    /** 진행 중인 호출의 줄을 잠근다. 잠근 뒤에 읽은 시각으로 저장할지 정한다. 거짓이면 다음 회차가 이미 닫았다. */
    public boolean lockIfRunning(OffsetDateTime baseAt, ApiType api) {
        return jdbc.sql("""
                SELECT 1 FROM refresh_call
                WHERE base_at = :baseAt AND api_type = :api AND status = 'RUNNING' FOR UPDATE
                """)
                .param("baseAt", baseAt)
                .param("api", api.name())
                .query(Integer.class)
                .optional()
                .isPresent();
    }

    /** 호출을 성공이나 실패로 끝낸다. 0이면 이미 끝난 호출이라 결과를 저장하지 않는다. */
    public int finishIfRunning(OffsetDateTime baseAt, ApiType api, CallOutcome outcome, OffsetDateTime finishedAt) {
        CallCounts counts = outcome.counts();
        CallReason reason = outcome.reason();
        return jdbc.sql("""
                UPDATE refresh_call
                SET status = :status, reason = :reason, attempt_count = :attemptCount, response_ms = :responseMs,
                    is_partial = :isPartial, policy_valid_from = :policyValidFrom,
                    policy_valid_until = :policyValidUntil, result_station_count = :resultStationCount,
                    held_station_count = :heldStationCount, standard_station_count = :standardStationCount,
                    plan_station_count = :planStationCount, pay_station_count = :payStationCount,
                    finished_at = :finishedAt
                WHERE base_at = :baseAt AND api_type = :api AND status = 'RUNNING'
                """)
                .param("status", outcome.isSuccess() ? "SUCCEEDED" : "FAILED")
                .param("reason", reason == null ? null : reason.name())
                .param("attemptCount", outcome.attemptCount())
                .param("responseMs", outcome.responseMs())
                .param("isPartial", outcome.isPartial())
                .param("policyValidFrom", outcome.policyValidFrom())
                .param("policyValidUntil", outcome.policyValidUntil())
                .param("resultStationCount", counts.resultStationCount())
                .param("heldStationCount", counts.heldStationCount())
                .param("standardStationCount", counts.standardStationCount())
                .param("planStationCount", counts.planStationCount())
                .param("payStationCount", counts.payStationCount())
                .param("finishedAt", finishedAt)
                .param("baseAt", baseAt)
                .param("api", api.name())
                .update();
    }

    /** 호출이 끝난 뒤의 예측 상태와, 회차를 닫을 때 보낼 경보를 남긴다. */
    public void saveState(OffsetDateTime baseAt, ApiType api, StateChange change) {
        RefreshStatus stateAfter = change.stateAfter();
        CallAlert alert = change.alert();
        jdbc.sql("""
                UPDATE refresh_call
                SET state_after = :stateAfter, is_state_changed = :isStateChanged, alert_type = :alertType
                WHERE base_at = :baseAt AND api_type = :api
                """)
                .param("stateAfter", stateAfter == null ? null : stateAfter.name())
                .param("isStateChanged", change.isStateChanged())
                .param("alertType", alert == null ? null : alert.name())
                .param("baseAt", baseAt)
                .param("api", api.name())
                .update();
    }

    /** 두 회차 사이(둘 다 포함)의 호출. 회차마다 API 순서대로 */
    public Map<OffsetDateTime, List<RefreshCall>> findBetween(OffsetDateTime first, OffsetDateTime last) {
        Map<OffsetDateTime, List<RefreshCall>> calls = new HashMap<>();
        jdbc
                .sql("SELECT * FROM refresh_call WHERE base_at BETWEEN :first AND :last")
                .param("first", first)
                .param("last", last)
                .query((rs, row) -> new RefreshCall(
                        rs.getObject("base_at", OffsetDateTime.class),
                        ApiType.valueOf(rs.getString("api_type")),
                        rs.getString("status"),
                        rs.getString("reason"),
                        rs.getString("request_id"),
                        rs.getObject("policy_seq", Long.class),
                        rs.getString("request_type"),
                        rs.getString("bundle_version"),
                        rs.getInt("attempt_count"),
                        rs.getObject("response_ms", Integer.class),
                        rs.getBoolean("is_partial"),
                        rs.getInt("result_station_count"),
                        rs.getInt("held_station_count"),
                        rs.getInt("standard_station_count"),
                        rs.getInt("plan_station_count"),
                        rs.getInt("pay_station_count"),
                        rs.getString("state_after"),
                        rs.getBoolean("is_state_changed"),
                        rs.getObject("finished_at", OffsetDateTime.class)))
                .list()
                .stream()
                .sorted(Comparator.comparing(RefreshCall::apiType))
                .forEach(call -> calls.computeIfAbsent(call.baseAt(), key -> new ArrayList<>())
                        .add(call));
        return calls;
    }

    public Optional<RequestType> findRequestType(OffsetDateTime baseAt) {
        return jdbc.sql("SELECT request_type FROM refresh_call WHERE base_at = :baseAt AND api_type = 'TRUCK'")
                .param("baseAt", baseAt)
                .query(String.class)
                .optional()
                .map(RequestType::valueOf);
    }

    /** 경보를 보낼 호출. API 순서대로 */
    public List<AlertedCall> findAlerted(OffsetDateTime baseAt) {
        return jdbc
                .sql("""
                SELECT c.api_type, c.alert_type, c.reason, s.last_success_base_at,
                       (SELECT min(f.base_at) FROM refresh_call f
                        WHERE f.api_type = c.api_type AND f.status = 'FAILED') AS first_failed_base_at
                FROM refresh_call c JOIN prediction_api_state s ON s.api_type = c.api_type
                WHERE c.base_at = :baseAt AND c.alert_type IS NOT NULL
                """)
                .param("baseAt", baseAt)
                .query((rs, row) -> new AlertedCall(
                        ApiType.valueOf(rs.getString("api_type")),
                        CallAlert.valueOf(rs.getString("alert_type")),
                        rs.getString("reason"),
                        rs.getObject("last_success_base_at", OffsetDateTime.class),
                        rs.getObject("first_failed_base_at", OffsetDateTime.class)))
                .list()
                .stream()
                .sorted((a, b) -> a.api().compareTo(b.api()))
                .toList();
    }

    /** 그 회차의 호출이 끝났는지. 회차를 아직 시작하지 못해 기록이 없어도 끝나지 않은 것이다. */
    public boolean isFinished(OffsetDateTime baseAt, ApiType api) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM refresh_call
                               WHERE base_at = :baseAt AND api_type = :api AND status <> 'RUNNING')
                """)
                .param("baseAt", baseAt)
                .param("api", api.name())
                .query(Boolean.class)
                .single();
    }

    /** 가장 최근에 끝난 호출의 회차. 성공과 실패를 가리지 않는다. */
    public Optional<OffsetDateTime> findLastFinished(ApiType api) {
        return jdbc.sql("""
                SELECT base_at FROM refresh_call WHERE api_type = :api AND status <> 'RUNNING'
                ORDER BY base_at DESC LIMIT 1
                """)
                .param("api", api.name())
                .query(OffsetDateTime.class)
                .optional();
    }

    /**
     * {@code now}에 유효한 마일리지 정책을 저장한 회차.
     *
     * @param since 이 회차까지는 유효 구간이 끝났다
     */
    public Optional<PolicyPeriod> findMileagePeriod(OffsetDateTime now, OffsetDateTime since) {
        return jdbc.sql("""
                SELECT base_at, policy_seq, policy_valid_from, policy_valid_until FROM refresh_call
                WHERE base_at > :since AND api_type = 'MILEAGE'
                  AND policy_valid_from <= :now AND policy_valid_until > :now
                """)
                .param("since", since)
                .param("now", now)
                .query((rs, row) -> new PolicyPeriod(
                        rs.getObject("base_at", OffsetDateTime.class),
                        rs.getLong("policy_seq"),
                        rs.getObject("policy_valid_from", OffsetDateTime.class),
                        rs.getObject("policy_valid_until", OffsetDateTime.class)))
                .optional();
    }
}
