package com.moduta.prediction.domain.relocation;

import java.time.OffsetDateTime;
import java.util.Collection;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 센터마다 지금 계획과 가장 최근 트럭 목표를 가리키는 행(ERD 3.17). */
@Repository
@RequiredArgsConstructor
public class CenterPlanStateRepository {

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
}
