package com.moduta.billing.domain.succession;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 이용권 승계 요청과, 원본이 같아 처음 건에 연결한 번호(ERD 3.7·3.8). */
@Repository
@RequiredArgsConstructor
public class SuccessionRequestRepository {

    /** 만료 전 발급과 환불 중 이용권, 결제 대기 주문이 있으면 승계 이용권을 발급하지 않는다(R-BIL-08). */
    private static final String BLOCKED = """
            (EXISTS (SELECT FROM pass p
                     WHERE p.user_id = %1$s AND p.tenant_id = %2$s
                       AND (p.status = 'REFUNDING'
                            OR (p.status = 'ISSUED' AND (p.expires_at IS NULL OR p.expires_at > :now))))
             OR EXISTS (SELECT FROM purchase_order o
                        WHERE o.user_id = %1$s AND o.tenant_id = %2$s AND o.status = 'PENDING'))
            """;

    private final JdbcClient jdbc;

    /**
     * 같은 반영 요청 번호를 차례로 처리하게 한다. 트랜잭션이 끝나면 풀린다.
     *
     * <p>처음 건의 번호와 연결한 번호는 테이블이 달라, 회원이 다르면 유일 제약도 회원 행도 둘이 겹치는 것을 막지 못한다.
     */
    public void lockNumber(String requestId) {
        jdbc.sql("""
                SELECT pg_advisory_xact_lock(hashtextextended(current_schema() || ':succession:' || :requestId, 0))
                """).param("requestId", requestId).query().singleRow();
    }

    /** 반영 요청 번호로 찾는다. 원본이 같아 연결한 번호면 처음 건을 돌려준다(D-BIL-48). */
    public Optional<SuccessionRecord> findRecord(String requestId) {
        return jdbc.sql("""
                SELECT * FROM succession_request
                WHERE request_id = COALESCE(
                    (SELECT request_id FROM succession_alias WHERE alias_request_id = :requestId), :requestId)
                """)
                .param("requestId", requestId)
                .query((rs, row) -> record(rs))
                .optional();
    }

    /** 한 지자체의 여러 번호를 한 번에 찾는다. 열쇠는 물어본 번호이고, 연결한 번호면 처음 건이 값이다. */
    public Map<String, SuccessionRecord> findRecords(String tenantId, Collection<String> requestIds) {
        Map<String, SuccessionRecord> found = new HashMap<>();
        jdbc.sql("""
                SELECT asked.request_id AS asked_request_id, r.*
                FROM unnest(:requestIds) AS asked (request_id)
                LEFT JOIN succession_alias a ON a.alias_request_id = asked.request_id
                JOIN succession_request r ON r.request_id = COALESCE(a.request_id, asked.request_id)
                WHERE r.tenant_id = :tenantId
                """)
                .param("requestIds", requestIds.toArray(String[]::new))
                .param("tenantId", tenantId)
                .query(rs -> {
                    found.put(rs.getString("asked_request_id"), record(rs));
                });
        return found;
    }

    /** 같은 원본으로 저장한 건. 보류하거나 거절한 건은 원본 중복에 들지 않는다(D-BIL-50). */
    public Optional<SuccessionRecord> findStoredByOrigin(String tenantId, String sourceSystemId, String sourcePassId) {
        return jdbc.sql("""
                SELECT * FROM succession_request
                WHERE tenant_id = :tenantId AND source_system_id = :sourceSystemId
                  AND source_pass_id = :sourcePassId AND outcome = 'STORED'
                """)
                .param("tenantId", tenantId)
                .param("sourceSystemId", sourceSystemId)
                .param("sourcePassId", sourcePassId)
                .query((rs, row) -> record(rs))
                .optional();
    }

    /** 처음 받은 요청을 판정 결과와 함께 남긴다. 다른 회원의 같은 원본이 먼저 저장됐으면 유일 제약에 걸린다. */
    public void insert(SuccessionRequest request, SuccessionDecision decision, OffsetDateTime receivedAt) {
        bind(jdbc.sql("""
                INSERT INTO succession_request
                    (request_id, user_id, tenant_id, source_system_id, source_pass_id, content_hash, product_name,
                     is_used, ride_minutes, valid_days, source_started_at, source_expires_at, source_status, outcome,
                     succession_id, initial_state, current_state, withdrawal_request_id, reject_reason, hold_reason,
                     received_at, issued_at, closed_at)
                VALUES (:requestId, :userId, :tenantId, :sourceSystemId, :sourcePassId, :contentHash, :productName,
                        :isUsed, :rideMinutes, :validDays, :sourceStartedAt, :sourceExpiresAt, :sourceStatus, :outcome,
                        :successionId, :state, :state, :withdrawalRequestId, :rejectReason, :holdReason, :now,
                        CASE WHEN :state = 'ISSUED' THEN CAST(:now AS timestamptz) END,
                        CASE WHEN :outcome = 'REJECTED' THEN CAST(:now AS timestamptz) END)
                """), decision, receivedAt)
                .param("requestId", request.requestId())
                .param("userId", request.userId())
                .param("tenantId", request.tenantId())
                .param("sourceSystemId", request.sourceSystemId())
                .param("sourcePassId", request.sourcePassId())
                .param("contentHash", request.contentHash())
                .param("productName", request.productName())
                .param("isUsed", request.isUsed())
                .param("rideMinutes", request.rideMinutes())
                .param("validDays", request.validDays())
                .param("sourceStartedAt", request.sourceStartedAt())
                .param("sourceExpiresAt", request.sourceExpiresAt())
                .param("sourceStatus", request.sourceStatus().name())
                .update();
    }

    /**
     * 탈퇴 처리 중으로 거절했던 요청을 다시 판정한 결과로 바꾼다. 이미 끝난 건이면 0
     *
     * <p>받은 순서의 기준인 처음 받은 시각과, 거절할 때의 탈퇴 요청 번호는 새 번호가 없으면 그대로 둔다.
     */
    public int redecideIfWithdrawing(String requestId, SuccessionDecision decision, OffsetDateTime now) {
        return bind(jdbc.sql("""
                UPDATE succession_request
                SET outcome = :outcome, succession_id = :successionId, initial_state = :state, current_state = :state,
                    withdrawal_request_id = COALESCE(:withdrawalRequestId, withdrawal_request_id),
                    reject_reason = :rejectReason, hold_reason = :holdReason,
                    issued_at = CASE WHEN :state = 'ISSUED' THEN CAST(:now AS timestamptz) END,
                    closed_at = CASE WHEN :outcome = 'REJECTED' THEN CAST(:now AS timestamptz) END
                WHERE request_id = :requestId AND outcome = 'WITHDRAWING'
                """), decision, now).param("requestId", requestId).update();
    }

    /** 원본이 같은 다른 번호를 처음 건에 연결한다. 탈퇴 처리 중으로 거절했던 번호면 그 기록 대신 연결만 남긴다. */
    public void linkAlias(String aliasRequestId, String requestId) {
        jdbc.sql("DELETE FROM succession_request WHERE request_id = ? AND outcome = 'WITHDRAWING'")
                .param(aliasRequestId)
                .update();
        jdbc.sql("INSERT INTO succession_alias (alias_request_id, request_id) VALUES (?, ?)")
                .param(aliasRequestId)
                .param(requestId)
                .update();
    }

    /** 지금 이용권이나 결제 대기 주문 때문에 발급할 수 없는지. 회원 행을 먼저 잡는다. */
    public boolean isBlocked(String userId, String tenantId, OffsetDateTime now) {
        return jdbc.sql("SELECT " + BLOCKED.formatted(":userId", ":tenantId"))
                .param("userId", userId)
                .param("tenantId", tenantId)
                .param("now", now)
                .query(Boolean.class)
                .single();
    }

    /**
     * 승계 대기를 발급하거나 끝낼 회원과 지자체를 찾는다. 막는 이용권·주문이 없거나 원래 만료 시각이 지난 것이 있고, 탈퇴 처리 중이 아닌 경우다. 잡지 않고 읽으므로 발급하기
     * 전에 다시 확인한다.
     *
     * @param after 앞 묶음의 마지막. 처음부터 찾으면 null
     */
    public List<IssuableSuccession> findIssuable(@Nullable IssuableSuccession after, OffsetDateTime now, int limit) {
        return jdbc.sql("""
                SELECT DISTINCT ON (s.user_id, s.tenant_id) s.user_id, s.tenant_id, s.succession_id
                FROM succession_request s
                WHERE s.current_state = 'WAITING' AND (s.user_id, s.tenant_id) > (:afterUserId, :afterTenantId)
                  AND NOT EXISTS (SELECT FROM withdrawal_lock w WHERE w.user_id = s.user_id AND w.status = 'PROCESSING')
                  AND (s.source_expires_at <= :now OR NOT %s)
                ORDER BY s.user_id, s.tenant_id, s.received_at, s.succession_id
                LIMIT :limit
                """.formatted(BLOCKED.formatted("s.user_id", "s.tenant_id")))
                .param("afterUserId", after == null ? "" : after.userId())
                .param("afterTenantId", after == null ? "" : after.tenantId())
                .param("now", now)
                .param("limit", limit)
                .query(IssuableSuccession.class)
                .list();
    }

    /** 이미 발급됐거나 끝난 승계 대기면 0 */
    public int issueIfWaiting(String requestId, OffsetDateTime issuedAt) {
        return jdbc.sql("""
                UPDATE succession_request SET current_state = 'ISSUED', issued_at = :issuedAt
                WHERE request_id = :requestId AND current_state = 'WAITING'
                """)
                .param("requestId", requestId)
                .param("issuedAt", issuedAt)
                .update();
    }

    /** 기다리는 동안 원래 만료 시각이 지난 것을 발급하지 않고 끝낸다. 회원 행을 먼저 잡는다. */
    public void lapseExpired(String userId, String tenantId, OffsetDateTime now) {
        jdbc.sql("""
                UPDATE succession_request SET current_state = 'LAPSED', closed_at = :now
                WHERE user_id = :userId AND tenant_id = :tenantId AND current_state = 'WAITING'
                  AND source_expires_at <= :now
                """)
                .param("userId", userId)
                .param("tenantId", tenantId)
                .param("now", now)
                .update();
    }

    /** 승계 대기를 발급할 순서대로 읽는다. 지자체를 정하지 않으면 전국이다. */
    public List<SuccessionWaiting> findWaiting(String userId, @Nullable String tenantId) {
        return jdbc.sql("""
                SELECT request_id, succession_id, tenant_id, product_name, ride_minutes, valid_days, received_at,
                       source_started_at, source_expires_at
                FROM succession_request
                WHERE user_id = :userId AND current_state = 'WAITING'
                  AND (CAST(:tenantId AS varchar) IS NULL OR tenant_id = :tenantId)
                ORDER BY received_at, succession_id
                """)
                .param("userId", userId)
                .param("tenantId", tenantId)
                .query(SuccessionWaiting.class)
                .list();
    }

    /** 승계 이용권의 반영 요청 번호로 저장 번호를 찾는다. */
    public Map<String, String> findSuccessionIds(Collection<String> requestIds) {
        Map<String, String> found = new HashMap<>();
        if (!requestIds.isEmpty()) {
            jdbc.sql("""
                    SELECT request_id, succession_id FROM succession_request
                    WHERE request_id = ANY(:requestIds) AND succession_id IS NOT NULL
                    """).param("requestIds", requestIds.toArray(String[]::new)).query(rs -> {
                found.put(rs.getString("request_id"), rs.getString("succession_id"));
            });
        }
        return found;
    }

    /** 탈퇴가 확정된 회원의 승계 대기를 발급하지 않고 소멸로 끝낸다. 회원 행을 먼저 잡는다. */
    public void voidWaiting(String userId, OffsetDateTime confirmedAt) {
        jdbc.sql("""
                UPDATE succession_request SET current_state = 'VOID', closed_at = :confirmedAt
                WHERE user_id = :userId AND current_state = 'WAITING'
                """).param("userId", userId).param("confirmedAt", confirmedAt).update();
    }

    /** 탈퇴 처리 중이라 저장하지 않은 요청을 어느 탈퇴 때 거절했든 최종 거절로 끝낸다(D-BIL-35). 회원 행을 먼저 잡는다. */
    public void rejectWithdrawing(String userId, OffsetDateTime confirmedAt) {
        jdbc.sql("""
                UPDATE succession_request
                SET outcome = 'REJECTED', reject_reason = 'WITHDRAWAL_CONFIRMED', closed_at = :confirmedAt
                WHERE user_id = :userId AND outcome = 'WITHDRAWING'
                """).param("userId", userId).param("confirmedAt", confirmedAt).update();
    }

    private static JdbcClient.StatementSpec bind(
            JdbcClient.StatementSpec sql, SuccessionDecision decision, OffsetDateTime now) {
        return sql.param("outcome", decision.outcome().name())
                .param("successionId", decision.successionId())
                .param("state", name(decision.initialState()))
                .param("withdrawalRequestId", decision.withdrawalRequestId())
                .param("rejectReason", name(decision.rejectReason()))
                .param("holdReason", name(decision.holdReason()))
                .param("now", now);
    }

    private static @Nullable String name(@Nullable Enum<?> value) {
        return value == null ? null : value.name();
    }

    /** 거절하거나 저장한 뒤에도 남겨 둔 탈퇴 요청 번호는 결과가 아니라서 빼고 읽는다. */
    private static SuccessionRecord record(ResultSet rs) throws SQLException {
        SuccessionOutcome outcome = SuccessionOutcome.valueOf(rs.getString("outcome"));
        SuccessionDecision decision = switch (outcome) {
            case STORED ->
                SuccessionDecision.stored(
                        rs.getString("succession_id"), SuccessionState.valueOf(rs.getString("initial_state")));
            case WITHDRAWING -> SuccessionDecision.withdrawing(rs.getString("withdrawal_request_id"));
            case REJECTED -> SuccessionDecision.rejected(SuccessionRejectReason.valueOf(rs.getString("reject_reason")));
            case HELD -> SuccessionDecision.held(SuccessionHoldReason.valueOf(rs.getString("hold_reason")));
        };
        return new SuccessionRecord(
                rs.getString("request_id"), rs.getString("user_id"), rs.getString("content_hash"), decision);
    }
}
