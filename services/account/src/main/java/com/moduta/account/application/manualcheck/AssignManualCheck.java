package com.moduta.account.application.manualcheck;

import static com.moduta.account.application.staff.StaffContacts.requestId;
import static com.moduta.account.domain.AccountError.*;

import com.moduta.account.application.staff.StaffAccess;
import com.moduta.account.application.staff.StaffActor;
import com.moduta.common.persistence.DatabaseTime;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-31 수동 확인 건 조회·배정. 해제도 배정 순서에 포함한다. */
@Service
@RequiredArgsConstructor
public class AssignManualCheck {
    private final StaffAccess access;
    private final JdbcClient jdbc;
    private final DatabaseTime time;
    private final ManualCheckAudit audit;

    public record Result(
            String result,
            String manualCheckId,
            @Nullable String assigneeAccountId,
            @Nullable String assigneeLoginId,
            long assignSeq,
            @Nullable OffsetDateTime assignedAt) {}

    private record Current(
            String status,
            @Nullable String tenant,
            @Nullable String assignee,
            long seq,
            @Nullable OffsetDateTime assignedAt) {}

    @Transactional
    public Result execute(
            StaffActor actor, String manualCheckId, @Nullable String assigneeAccountId, long expected, String reason) {
        access.require(actor, "ROOT");
        String id = requestId(manualCheckId);
        String next = assigneeAccountId == null ? null : requestId(assigneeAccountId);
        if (expected < 0 || expected > 9007199254740991L) throw ACC_INVALID_REQUEST.failure();
        String validatedReason = ManualCheckReason.validate(reason);
        lockOrigin(id);
        var current = jdbc.sql("""
            SELECT status,tenant_id,assignee_id,assign_seq,assigned_at
            FROM manual_check WHERE manual_check_id=? FOR UPDATE
            """)
                .param(id)
                .query((r, n) -> new Current(
                        r.getString("status"),
                        r.getString("tenant_id"),
                        r.getString("assignee_id"),
                        r.getLong("assign_seq"),
                        ManualCheckSummary.optionalTime(r.getTimestamp("assigned_at"))))
                .optional()
                .orElseThrow(ACC_MANUAL_CHECK_NOT_FOUND::failure);
        if (!current.status().equals("OPEN")) throw ACC_MANUAL_CHECK_CLOSED.failure();
        if (Objects.equals(next, current.assignee()) && (current.seq() == expected || current.seq() == expected + 1))
            return new Result("UNCHANGED", id, next, currentLogin(next), current.seq(), current.assignedAt());
        if (current.seq() != expected) throw ACC_ASSIGN_SEQ_MISMATCH.failure();

        String login = next == null ? null : lockOperator(next);
        var now = time.now();
        int changed = jdbc.sql("""
            UPDATE manual_check SET assignee_id=?,assigned_by=?,assigned_at=?,assign_seq=assign_seq+1
            WHERE manual_check_id=? AND status='OPEN' AND assign_seq=?
            """)
                .param(next)
                .params(actor.id(), Timestamp.from(now), id, expected)
                .update();
        if (changed != 1) throw ACC_ASSIGN_SEQ_MISMATCH.failure();
        audit.record(actor, "MANUAL_CHECK_ASSIGNED", id, next, current.tenant(), validatedReason, now);
        return new Result(
                next == null ? "UNASSIGNED" : "ASSIGNED",
                id,
                next,
                login,
                expected + 1,
                now.atOffset(ZoneOffset.ofHours(9)));
    }

    // close_manual_check와 같은 순서로 원 요청을 먼저 잠근다. 배정 갱신 트리거도 이 행을 읽는다.
    private void lockOrigin(String id) {
        boolean withdrawal =
                jdbc.sql("""
            SELECT w.withdrawal_id FROM withdrawal_request w JOIN manual_check m ON m.withdrawal_id=w.withdrawal_id
            WHERE m.manual_check_id=? FOR SHARE OF w
            """).param(id).query(String.class).optional().isPresent();
        if (!withdrawal
                && jdbc.sql("""
            SELECT d.stop_id FROM driver_stop_request d JOIN manual_check m ON m.stop_id=d.stop_id AND m.tenant_id=d.tenant_id
            WHERE m.manual_check_id=? FOR SHARE OF d
            """).param(id).query(String.class).optional().isEmpty())
            throw ACC_MANUAL_CHECK_NOT_FOUND.failure();
    }

    // 잠금 전에 조인하면 대기 중 바뀐 담당자와 이전 로그인 ID가 섞일 수 있다.
    private @Nullable String currentLogin(@Nullable String assignee) {
        if (assignee == null) return null;
        return jdbc.sql(
                        "SELECT login_id FROM account WHERE account_id=? AND tenant_id IS NULL AND role_code='ACCOUNT_OPERATOR'")
                .param(assignee)
                .query(String.class)
                .single();
    }

    private String lockOperator(String id) {
        return jdbc.sql("""
            SELECT login_id,status FROM account
            WHERE account_id=? AND tenant_id IS NULL AND role_code='ACCOUNT_OPERATOR' FOR SHARE
            """)
                .param(id)
                .query((r, n) -> {
                    if (!"ACTIVE".equals(r.getString("status"))) throw ACC_OPERATOR_NOT_ACTIVE.failure();
                    return r.getString("login_id");
                })
                .optional()
                .orElseThrow(ACC_ACCOUNT_NOT_FOUND::failure);
    }
}
