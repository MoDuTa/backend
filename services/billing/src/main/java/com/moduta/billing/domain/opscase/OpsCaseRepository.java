package com.moduta.billing.domain.opscase;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** 사람이 확인할 건(ERD 3.16)과 그 이력(ERD 3.17). */
@Repository
@RequiredArgsConstructor
public class OpsCaseRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** 건을 열고 이력을 함께 남긴다. 할 일이 없는 종류는 바로 닫는다(D-BIL-70). 같은 종류의 같은 대상이 이미 있으면 0 */
    public int insertIfAbsent(OpsCase opsCase) {
        return insert(opsCase, opsCase.type().isClosedOnOpen());
    }

    /** 이미 풀린 일이라 닫힌 기록만 남긴다. 같은 종류의 같은 대상이 이미 있으면 0 */
    public int insertClosedIfAbsent(OpsCase opsCase) {
        return insert(opsCase, true);
    }

    private int insert(OpsCase opsCase, boolean isClosed) {
        @Nullable Map<String, ?> detail = opsCase.detail();
        return jdbc.sql("""
                WITH opened AS (
                    INSERT INTO ops_case
                        (case_id, case_type, handling, target_type, target_id, tenant_id, user_id, detail, opened_at,
                         status, closed_at)
                    VALUES (:caseId, :type, :handling, :target, :targetId, :tenantId, :userId, CAST(:detail AS jsonb),
                            :openedAt, CASE WHEN :isClosed THEN 'CLOSED' ELSE 'OPEN' END,
                            CASE WHEN :isClosed THEN CAST(:openedAt AS timestamptz) END)
                    ON CONFLICT (case_type, target_type, target_id) DO NOTHING
                    RETURNING case_id, opened_at, status
                ), history AS (
                    INSERT INTO ops_case_history (case_id, action, actor_type, occurred_at)
                    SELECT case_id, step.action, 'SYSTEM', opened_at
                    FROM opened CROSS JOIN (VALUES (1, 'OPENED'), (2, 'CLOSED')) AS step (seq, action)
                    WHERE step.action = 'OPENED' OR opened.status = 'CLOSED'
                    ORDER BY step.seq
                )
                SELECT count(*) FROM opened
                """)
                .param("caseId", opsCase.caseId())
                .param("type", opsCase.type().name())
                .param("handling", opsCase.type().getHandling().name())
                .param("target", opsCase.target().name())
                .param("targetId", opsCase.targetId())
                .param("tenantId", opsCase.tenantId(), Types.VARCHAR)
                .param("userId", opsCase.userId(), Types.VARCHAR)
                .param("detail", detail == null ? null : json.writeValueAsString(detail), Types.VARCHAR)
                .param("openedAt", opsCase.openedAt())
                .param("isClosed", isClosed)
                .query(Integer.class)
                .single();
    }

    /** 맞는 탈퇴 확정을 반영한 회원의 충돌 건을 모두 닫고 이력을 남긴다(D-BIL-70). 회원 행을 먼저 잡는다. */
    public int closeWithdrawalConflicts(String userId, OffsetDateTime closedAt) {
        return jdbc.sql("""
                WITH closed AS (
                    UPDATE ops_case SET status = 'CLOSED', closed_at = :closedAt
                    WHERE case_type = 'WITHDRAWAL_CONFLICT' AND user_id = :userId AND status = 'OPEN'
                    RETURNING case_id
                )
                INSERT INTO ops_case_history (case_id, action, actor_type, occurred_at)
                SELECT case_id, 'CLOSED', 'SYSTEM', :closedAt FROM closed
                """).param("userId", userId).param("closedAt", closedAt).update();
    }

    /**
     * 열린 탈퇴 확정 충돌 건에 account 담당자가 다시 보낸 확정을 남긴다(D-BIL-40).
     *
     * @param lockedRequestId 지금 진행 중인 잠금의 탈퇴 요청 번호. 없으면 null
     * @param replayedAt 그 확정을 보낸 시각. 건을 연 때와 마지막으로 남긴 확정보다 늦을 때만 남긴다
     * @return 다시 알릴 건의 번호. 자동 재전송이거나 이미 남긴 확정이거나 닫힌 건이면 비어 있다
     */
    public Optional<String> markWithdrawalConflictReplayed(
            String requestId, @Nullable String lockedRequestId, OffsetDateTime replayedAt) {
        return jdbc.sql("""
                UPDATE ops_case
                SET detail = detail || jsonb_build_object('lockedWithdrawalRequestId', CAST(:lockedRequestId AS text),
                                                          'lastReplayedAt', CAST(:replayedAt AS timestamptz))
                WHERE case_type = 'WITHDRAWAL_CONFLICT' AND target_type = 'WITHDRAWAL' AND target_id = :requestId
                  AND status = 'OPEN'
                  AND coalesce(CAST(detail ->> 'lastReplayedAt' AS timestamptz), opened_at) < :replayedAt
                RETURNING case_id
                """)
                .param("requestId", requestId)
                .param("lockedRequestId", lockedRequestId, Types.VARCHAR)
                .param("replayedAt", replayedAt)
                .query(String.class)
                .optional();
    }

    /** 환불이 완료된 정정의 차액 환불 실패 건을 닫고 이력을 남긴다(D-BIL-51). 앞 시도에서 연 건도 닫는다. */
    public int closeDiffRefundFailures(String rentalId, long revision, OffsetDateTime closedAt) {
        return jdbc.sql("""
                WITH closed AS (
                    UPDATE ops_case SET status = 'CLOSED', closed_at = :closedAt
                    WHERE case_type = 'DIFF_REFUND_FAILED' AND target_type = 'DIFF_REFUND' AND status = 'OPEN'
                      AND target_id IN (SELECT refund_reason_id FROM diff_refund
                                        WHERE rental_id = :rentalId AND revision = :revision)
                    RETURNING case_id
                )
                INSERT INTO ops_case_history (case_id, action, actor_type, occurred_at)
                SELECT case_id, 'CLOSED', 'SYSTEM', :closedAt FROM closed
                """)
                .param("rentalId", rentalId)
                .param("revision", revision)
                .param("closedAt", closedAt)
                .update();
    }
}
