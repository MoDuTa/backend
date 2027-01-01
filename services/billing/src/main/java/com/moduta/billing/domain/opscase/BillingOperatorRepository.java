package com.moduta.billing.domain.opscase;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 청구 담당 계정의 상태 사본(ERD 3.18). 상태를 바꾼 쪽은 같은 트랜잭션의 다음 문장에서 그 계정의 배정을 푼다. */
@Repository
@RequiredArgsConstructor
public class BillingOperatorRepository {

    private final JdbcClient jdbc;

    public Optional<BillingOperator> find(String accountId) {
        return jdbc.sql("SELECT * FROM billing_operator WHERE account_id = ?")
                .param(accountId)
                .query((rs, row) -> operator(rs))
                .optional();
    }

    /** 커밋할 때까지 상태가 바뀌지 않게 잡고 읽는다. 배정과 처리가 계정 중지와 겹쳐도 한쪽이 먼저 끝난다. */
    public Optional<BillingOperator> findForShare(String accountId) {
        return jdbc.sql("SELECT * FROM billing_operator WHERE account_id = ? FOR SHARE")
                .param(accountId)
                .query((rs, row) -> operator(rs))
                .optional();
    }

    /** 사본에 있는 모든 계정. 하루 한 번 대조가 account를 부르기 전에 읽어 둔다. */
    public List<OperatorState> findAllStates() {
        return jdbc.sql("SELECT account_id, status, state_version FROM billing_operator")
                .query((rs, row) -> new OperatorState(
                        rs.getString("account_id"),
                        OperatorStatus.valueOf(rs.getString("status")),
                        rs.getLong("state_version")))
                .list();
    }

    /** 배정할 수 있는 계정을 계정 번호 순서로 읽는다(D-BIL-52). */
    public List<AssignableOperator> findAssignable(@Nullable String afterAccountId, int limit) {
        return jdbc.sql("""
                SELECT o.account_id, o.state_version, o.synced_at,
                       (SELECT COUNT(*) FROM ops_case c
                        WHERE c.assignee_id = o.account_id AND c.status = 'OPEN') AS open_case_count
                FROM billing_operator o
                WHERE o.status = 'ACTIVE' AND NOT o.is_blocked AND o.account_id > COALESCE(:afterAccountId, '')
                ORDER BY o.account_id LIMIT :limit
                """)
                .param("afterAccountId", afterAccountId, Types.VARCHAR)
                .param("limit", limit)
                .query((rs, row) -> new AssignableOperator(
                        rs.getString("account_id"),
                        rs.getLong("state_version"),
                        rs.getLong("open_case_count"),
                        rs.getObject("synced_at", OffsetDateTime.class)))
                .list();
    }

    /** 처음 받은 계정이거나 사본보다 큰 버전이면 저장하고 차단을 푼다. 늦게 온 버전이면 0 */
    public int saveIfNewer(OperatorState state, OffsetDateTime syncedAt) {
        return jdbc.sql("""
                INSERT INTO billing_operator (account_id, status, state_version, synced_at)
                VALUES (:accountId, :status, :stateVersion, :syncedAt)
                ON CONFLICT (account_id) DO UPDATE
                SET status = EXCLUDED.status, state_version = EXCLUDED.state_version, is_blocked = false,
                    synced_at = EXCLUDED.synced_at
                WHERE billing_operator.state_version < EXCLUDED.state_version
                """)
                .param("accountId", state.accountId())
                .param("status", state.status().name())
                .param("stateVersion", state.stateVersion())
                .param("syncedAt", syncedAt)
                .update();
    }

    /** 같은 버전인데 상태가 다르면 어느 쪽이 맞는지 모르므로 확인할 때까지 막는다. */
    public int blockIfConflicting(OperatorState state) {
        return jdbc.sql("""
                UPDATE billing_operator SET is_blocked = true
                WHERE account_id = :accountId AND state_version = :stateVersion AND status <> :status
                """)
                .param("accountId", state.accountId())
                .param("stateVersion", state.stateVersion())
                .param("status", state.status().name())
                .update();
    }

    /**
     * 같은 버전의 사본을 원본의 상태로 맞추고 차단을 푼다(D-BIL-46).
     *
     * @param source account가 준 상태
     * @param statusBefore account를 부르기 전에 읽어 둔 사본의 상태. 그사이 다른 대조가 바꿨으면 0
     */
    public int correctIfUnchanged(OperatorState source, OperatorStatus statusBefore, OffsetDateTime syncedAt) {
        return jdbc.sql("""
                UPDATE billing_operator SET status = :status, is_blocked = false, synced_at = :syncedAt
                WHERE account_id = :accountId AND state_version = :stateVersion AND status = :statusBefore
                """)
                .param("accountId", source.accountId())
                .param("status", source.status().name())
                .param("stateVersion", source.stateVersion())
                .param("statusBefore", statusBefore.name())
                .param("syncedAt", syncedAt)
                .update();
    }

    /** 원본에서 없어진 계정을 중지로 바꾼다. 읽어 둔 뒤 버전이 바뀌었거나 이미 중지면 0 */
    public int stopIfUnchanged(OperatorState before, OffsetDateTime syncedAt) {
        return jdbc.sql("""
                UPDATE billing_operator SET status = 'STOPPED', synced_at = :syncedAt
                WHERE account_id = :accountId AND state_version = :stateVersion AND status = 'ACTIVE'
                """)
                .param("accountId", before.accountId())
                .param("stateVersion", before.stateVersion())
                .param("syncedAt", syncedAt)
                .update();
    }

    private static BillingOperator operator(ResultSet rs) throws SQLException {
        return new BillingOperator(
                rs.getString("account_id"),
                OperatorStatus.valueOf(rs.getString("status")),
                rs.getLong("state_version"),
                rs.getBoolean("is_blocked"));
    }
}
