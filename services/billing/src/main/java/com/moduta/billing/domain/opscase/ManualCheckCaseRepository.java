package com.moduta.billing.domain.opscase;

import com.moduta.billing.domain.opscase.ManualCheckCase.Assignment;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * 담당자에게 배정하는 건의 배정과 처리(ERD 3.16, 3.17). 건을 바꿀 때마다 이력을 함께 남긴다.
 *
 * <p>담당 계정도 잡는 쪽은 담당 계정을 먼저 잡는다. 순서가 엇갈리면 계정 중지와 서로 기다리다 멈춘다.
 */
@Repository
@RequiredArgsConstructor
public class ManualCheckCaseRepository {

    private static final TypeReference<Map<String, @Nullable Object>> DETAIL = new TypeReference<>() {};
    private static final String AFTER = " AND (c.opened_at, c.case_id) > (:afterOpenedAt, :afterCaseId)";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** 열린 건을 연 시각 순서로 읽는다. */
    public List<ManualCheckCase> findOpen(AssignState state, @Nullable CasePosition after, int limit) {
        String assigned = switch (state) {
            case WAITING -> " AND c.assignee_id IS NULL";
            case ASSIGNED -> " AND c.assignee_id IS NOT NULL";
            case ALL -> "";
        };
        return findOpen(assigned, Map.of(), after, limit);
    }

    /**
     * 담당 계정의 이 버전에 배정된 열린 건을 연 시각 순서로 읽는다.
     *
     * <p>계정을 확인한 뒤 읽기 전에 그 계정이 재개돼 새로 배정됐을 수 있어, 계정 번호만으로 찾으면 이전 로그인에 새 건이 보인다(F-BIL-21 E3).
     */
    public List<ManualCheckCase> findOpenOf(BillingOperator operator, @Nullable CasePosition after, int limit) {
        return findOpen(
                " AND c.assignee_id = :assigneeId AND c.assignee_version = :assigneeVersion",
                Map.of("assigneeId", operator.accountId(), "assigneeVersion", operator.stateVersion()),
                after,
                limit);
    }

    private List<ManualCheckCase> findOpen(
            String condition, Map<String, ?> params, @Nullable CasePosition after, int limit) {
        JdbcClient.StatementSpec query = jdbc.sql(
                        "SELECT c.* FROM ops_case c WHERE c.handling = 'ASSIGN' AND c.status = 'OPEN'"
                                + condition
                                + (after == null ? "" : AFTER)
                                + " ORDER BY c.opened_at, c.case_id LIMIT :limit")
                .params(params)
                .param("limit", limit);
        if (after != null) {
            query = query.param("afterOpenedAt", after.openedAt()).param("afterCaseId", after.caseId());
        }
        return query.query((rs, row) -> manualCheckCase(rs)).list();
    }

    public Optional<ManualCheckCase> find(String caseId) {
        return jdbc.sql("SELECT * FROM ops_case WHERE case_id = ? AND handling = 'ASSIGN'")
                .param(caseId)
                .query((rs, row) -> manualCheckCase(rs))
                .optional();
    }

    /** 배정하거나 처리하는 쪽끼리 차례를 세우고 읽는다. */
    public Optional<ManualCheckCase> findForUpdate(String caseId) {
        return jdbc.sql("SELECT * FROM ops_case WHERE case_id = ? AND handling = 'ASSIGN' FOR UPDATE")
                .param(caseId)
                .query((rs, row) -> manualCheckCase(rs))
                .optional();
    }

    /** 정정 하나의 열린 차액 환불 실패 건을 잡고 읽는다. 정정 하나에 한 건이다(D-BIL-68). 회원 행을 잡은 뒤에 부른다. */
    public Optional<ManualCheckCase> findOpenDiffRefundFailureForUpdate(String rentalId, long revision) {
        return jdbc.sql("""
                SELECT * FROM ops_case
                WHERE case_type = 'DIFF_REFUND_FAILED' AND target_type = 'DIFF_REFUND' AND status = 'OPEN'
                  AND target_id IN (SELECT refund_reason_id FROM diff_refund
                                    WHERE rental_id = :rentalId AND revision = :revision)
                ORDER BY opened_at DESC, case_id DESC LIMIT 1 FOR UPDATE
                """)
                .param("rentalId", rentalId)
                .param("revision", revision)
                .query((rs, row) -> manualCheckCase(rs))
                .optional();
    }

    /** 중앙 MASTER가 정한 담당 계정에 배정한다. 읽은 뒤 배정이 바뀌었거나 닫혔으면 0 */
    public int assignIfUnchanged(
            ManualCheckCase before, BillingOperator operator, String masterId, OffsetDateTime assignedAt) {
        @Nullable Assignment previous = before.assignment();
        return jdbc.sql("""
                WITH assigned AS (
                    UPDATE ops_case
                    SET assignee_id = :assigneeId, assignee_version = :assigneeVersion, assigned_by = :masterId,
                        assigned_at = :assignedAt, assign_seq = assign_seq + 1
                    WHERE case_id = :caseId AND assign_seq = :assignSeq AND status = 'OPEN'
                    RETURNING case_id, assign_seq
                )
                INSERT INTO ops_case_history
                    (case_id, action, actor_type, actor_id, assign_seq, from_assignee_id, to_assignee_id, occurred_at)
                SELECT case_id, 'ASSIGNED', 'MASTER', :masterId, assign_seq, :previousAssigneeId, :assigneeId, :assignedAt
                FROM assigned
                """)
                .param("caseId", before.caseId())
                .param("assignSeq", before.assignSeq())
                .param("assigneeId", operator.accountId())
                .param("assigneeVersion", operator.stateVersion())
                .param("masterId", masterId)
                .param("previousAssigneeId", previous == null ? null : previous.assigneeId(), Types.VARCHAR)
                .param("assignedAt", assignedAt)
                .update();
    }

    /** 같은 담당 계정에 다시 알리려고 배정 변경 순서만 올린다(D-BIL-68). 읽은 뒤 배정이 바뀌었거나 닫혔으면 0 */
    public int renewAssignmentIfUnchanged(ManualCheckCase before, Assignment current, OffsetDateTime renewedAt) {
        return jdbc.sql("""
                WITH renewed AS (
                    UPDATE ops_case SET assign_seq = assign_seq + 1
                    WHERE case_id = :caseId AND assign_seq = :assignSeq AND status = 'OPEN' AND assignee_id = :assigneeId
                    RETURNING case_id, assign_seq
                )
                INSERT INTO ops_case_history
                    (case_id, action, actor_type, assign_seq, from_assignee_id, to_assignee_id, occurred_at)
                SELECT case_id, 'ASSIGNED', 'SYSTEM', assign_seq, :assigneeId, :assigneeId, :renewedAt FROM renewed
                """)
                .param("caseId", before.caseId())
                .param("assignSeq", before.assignSeq())
                .param("assigneeId", current.assigneeId())
                .param("renewedAt", renewedAt)
                .update();
    }

    /**
     * 중지됐거나 배정한 뒤 버전이 오른 계정의 열린 배정을 모두 푼다(D-BIL-46). 계정의 상태를 바꾼 뒤 같은 트랜잭션에서 부른다.
     *
     * <p>계정의 상태와 한 문장으로 합치지 않는다. 배정이 계정을 잡고 있던 동안 넣은 건은 그 배정이 끝난 뒤에 시작한 문장에만 보인다.
     */
    public List<ReleasedCase> releaseOutdated(String accountId, OffsetDateTime releasedAt) {
        return jdbc.sql("""
                WITH outdated AS (
                    SELECT c.case_id
                    FROM ops_case c JOIN billing_operator o ON o.account_id = c.assignee_id
                    WHERE c.assignee_id = :accountId AND c.status = 'OPEN'
                      AND (o.status = 'STOPPED' OR c.assignee_version < o.state_version)
                    ORDER BY c.case_id FOR UPDATE OF c
                ), released AS (
                    UPDATE ops_case c
                    SET assignee_id = NULL, assignee_version = NULL, assigned_by = NULL, assigned_at = NULL,
                        assign_seq = c.assign_seq + 1
                    FROM outdated WHERE c.case_id = outdated.case_id
                    RETURNING c.case_id, c.case_type, c.tenant_id, c.assign_seq
                ), recorded AS (
                    INSERT INTO ops_case_history
                        (case_id, action, actor_type, assign_seq, from_assignee_id, occurred_at)
                    SELECT case_id, 'RELEASED', 'SYSTEM', assign_seq, :accountId, :releasedAt FROM released
                )
                SELECT case_id, case_type, tenant_id, assign_seq FROM released ORDER BY case_id
                """)
                .param("accountId", accountId)
                .param("releasedAt", releasedAt)
                .query((rs, row) -> new ReleasedCase(
                        rs.getString("case_id"),
                        OpsCaseType.valueOf(rs.getString("case_type")),
                        rs.getString("tenant_id"),
                        rs.getLong("assign_seq")))
                .list();
    }

    /** 담당자가 원거래를 대조하고 닫는다(D-BIL-51). 이미 닫혔거나 본인 배정이 아니면 0 */
    public int closeIfOpen(String caseId, String assigneeId, CheckRecord check, OffsetDateTime closedAt) {
        int closed = jdbc.sql("""
                UPDATE ops_case SET status = 'CLOSED', closed_at = :closedAt
                WHERE case_id = :caseId AND status = 'OPEN' AND assignee_id = :assigneeId
                """)
                .param("caseId", caseId)
                .param("assigneeId", assigneeId)
                .param("closedAt", closedAt)
                .update();
        if (closed == 1) {
            recordCheck(caseId, assigneeId, "CLOSED", check, closedAt);
        }
        return closed;
    }

    /** 담당자가 차액 환불을 다시 시작한 것을 남긴다. 건은 열어 둔다. */
    public void recordRestart(String caseId, String operatorId, CheckRecord check, OffsetDateTime restartedAt) {
        recordCheck(caseId, operatorId, "RESTARTED", check, restartedAt);
    }

    private void recordCheck(String caseId, String operatorId, String action, CheckRecord check, OffsetDateTime at) {
        jdbc.sql("""
                INSERT INTO ops_case_history
                    (case_id, action, actor_type, actor_id, check_result, reason, occurred_at)
                VALUES (:caseId, 'CHECKED', 'OPERATOR', :operatorId, :checkResult, NULL, :at),
                       (:caseId, :action, 'OPERATOR', :operatorId, NULL, :reason, :at)
                """)
                .param("caseId", caseId)
                .param("operatorId", operatorId)
                .param("action", action)
                .param("checkResult", check.checkResult())
                .param("reason", check.reason())
                .param("at", at)
                .update();
    }

    /** 건에 한 일을 일어난 순서로 읽는다. 이력은 건을 잡고 넣으므로 넣은 순서가 일어난 순서다. 시각은 기다리기 전에 읽었을 수 있어 정렬에 쓰지 않는다. */
    public List<OpsCaseHistory> findHistory(String caseId) {
        return jdbc.sql("""
                SELECT action, actor_type, actor_id, reason, check_result, occurred_at
                FROM ops_case_history WHERE case_id = ? ORDER BY history_id
                """)
                .param(caseId)
                .query((rs, row) -> new OpsCaseHistory(
                        rs.getString("action"),
                        rs.getString("actor_type"),
                        rs.getString("actor_id"),
                        rs.getString("reason"),
                        rs.getString("check_result"),
                        rs.getObject("occurred_at", OffsetDateTime.class)))
                .list();
    }

    /**
     * 담당자가 적은 증빙. 둘 다 있어야 한다(D-BIL-36).
     *
     * @param checkResult 원거래 대조 결과
     * @param reason 조치 사유
     */
    public record CheckRecord(String checkResult, String reason) {}

    private ManualCheckCase manualCheckCase(ResultSet rs) throws SQLException {
        @Nullable String assigneeId = rs.getString("assignee_id");
        @Nullable String detail = rs.getString("detail");
        return new ManualCheckCase(
                rs.getString("case_id"),
                OpsCaseType.valueOf(rs.getString("case_type")),
                OpsCaseTarget.valueOf(rs.getString("target_type")),
                rs.getString("target_id"),
                rs.getString("tenant_id"),
                rs.getString("user_id"),
                detail == null ? null : json.readValue(detail, DETAIL),
                assigneeId == null
                        ? null
                        : new Assignment(
                                assigneeId,
                                rs.getLong("assignee_version"),
                                rs.getObject("assigned_at", OffsetDateTime.class)),
                rs.getLong("assign_seq"),
                rs.getObject("opened_at", OffsetDateTime.class),
                rs.getObject("closed_at", OffsetDateTime.class));
    }
}
