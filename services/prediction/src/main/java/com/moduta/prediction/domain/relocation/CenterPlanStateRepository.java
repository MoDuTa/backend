package com.moduta.prediction.domain.relocation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 센터마다 지금 계획과 가장 최근 트럭 목표를 가리키는 행(ERD 3.17). */
@Repository
@RequiredArgsConstructor
public class CenterPlanStateRepository {

    /** 트럭 목표를 아직 받지 않은 센터는 계획의 초기 목표를 쓴다. */
    private static final String SELECT_PLAN = """
            SELECT c.center_id, c.plan_id, p.valid_from, p.valid_until, c.target_base_at IS NOT NULL AS has_target,
                   coalesce(t.base_at, p.base_at) AS target_base_at,
                   coalesce(t.valid_from, p.valid_from) AS target_valid_from,
                   coalesce(t.valid_until, p.initial_target_until) AS target_valid_until,
                   c.last_policy_seq, c.last_base_at
            FROM center_plan_state c
            JOIN relocation_plan p ON p.center_id = c.center_id AND p.plan_id = c.plan_id
            LEFT JOIN truck_target t ON t.center_id = c.center_id AND t.base_at = c.target_base_at
            """;

    private final JdbcClient jdbc;

    /** 새 계획을 가리킨다. 앞 계획의 트럭 목표는 비운다. 0이면 순번이 더 큰 결과가 이미 있다. */
    public int savePlanIfNewer(String centerId, String planId, long policySeq, OffsetDateTime baseAt) {
        return jdbc.sql("""
                INSERT INTO center_plan_state (center_id, plan_id, last_policy_seq, last_base_at)
                VALUES (:centerId, :planId, :policySeq, :baseAt)
                ON CONFLICT (center_id) DO UPDATE
                SET plan_id = EXCLUDED.plan_id, target_base_at = NULL, last_policy_seq = EXCLUDED.last_policy_seq,
                    last_base_at = EXCLUDED.last_base_at
                WHERE center_plan_state.last_policy_seq < EXCLUDED.last_policy_seq
                """)
                .param("centerId", centerId)
                .param("planId", planId)
                .param("policySeq", policySeq)
                .param("baseAt", baseAt)
                .update();
    }

    /** 이번에 계획을 저장하지 못한 센터의 옛 계획을 더 쓰지 않게 지운다(D-PRD-34). */
    public int deleteExcept(Collection<String> centerIds) {
        return jdbc.sql("DELETE FROM center_plan_state WHERE center_id <> ALL (CAST(:centerIds AS varchar[]))")
                .param("centerIds", centerIds.toArray(String[]::new))
                .update();
    }

    /** 이번 트럭 목표를 가리킨다. 0이면 지금 계획이 바뀌었거나 순번이 더 큰 결과가 이미 있다. */
    public int saveTargetIfNewer(String centerId, String planId, long policySeq, OffsetDateTime baseAt) {
        return jdbc.sql("""
                UPDATE center_plan_state
                SET target_base_at = :baseAt, last_policy_seq = :policySeq, last_base_at = :baseAt
                WHERE center_id = :centerId AND plan_id = :planId AND last_policy_seq < :policySeq
                """)
                .param("baseAt", baseAt)
                .param("policySeq", policySeq)
                .param("centerId", centerId)
                .param("planId", planId)
                .update();
    }

    /** 센터마다 마지막으로 받은 계획. 적용 구간이 끝난 것도 들어 있다. */
    public List<CenterPlan> findPlans() {
        return jdbc.sql(SELECT_PLAN).query(CenterPlanStateRepository::plan).list();
    }

    public Optional<CenterPlan> findPlan(String centerId) {
        return jdbc.sql(SELECT_PLAN + "WHERE c.center_id = :centerId")
                .param("centerId", centerId)
                .query(CenterPlanStateRepository::plan)
                .optional();
    }

    private static CenterPlan plan(ResultSet rs, int row) throws SQLException {
        return new CenterPlan(
                rs.getString("center_id"),
                rs.getString("plan_id"),
                rs.getObject("valid_from", OffsetDateTime.class),
                rs.getObject("valid_until", OffsetDateTime.class),
                rs.getBoolean("has_target") ? TargetSource.TARGET : TargetSource.PLAN,
                rs.getObject("target_base_at", OffsetDateTime.class),
                rs.getObject("target_valid_from", OffsetDateTime.class),
                rs.getObject("target_valid_until", OffsetDateTime.class),
                rs.getLong("last_policy_seq"),
                rs.getObject("last_base_at", OffsetDateTime.class));
    }
}
