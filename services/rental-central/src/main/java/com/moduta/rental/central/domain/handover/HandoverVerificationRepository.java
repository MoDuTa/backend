package com.moduta.rental.central.domain.handover;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** 철거 전 상세 인수의 검증 기록(ERD 3.43) */
@Repository
@RequiredArgsConstructor
public class HandoverVerificationRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    /**
     * 같은 지자체의 상세 보존, 검증 확정, 조회 전환을 차례로 처리하게 한다(D-RNT-210). 트랜잭션이 끝나면 풀린다.
     *
     * <p>READ COMMITTED에서 불러야 한다. REPEATABLE READ면 기다리는 동안 커밋된 것이 다음 문장에서도 보이지 않는다.
     */
    public void lockTenant(String tenantId) {
        jdbc.sql("""
                SELECT pg_advisory_xact_lock(hashtextextended(current_schema() || ':handover:' || :tenantId, 0))
                """).param("tenantId", tenantId).query().singleRow();
    }

    /** 그 지자체의 상세 조회처를 중앙으로 전환했는지. 되돌리면 전환 시각이 비워진다. */
    public boolean isSwitched(String tenantId) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM handover_verification WHERE prev_tenant_id = :tenantId AND switched_at IS NOT NULL)
                """).param("tenantId", tenantId).query(Boolean.class).single();
    }

    /** 지금 전환된 차수. 없으면 가장 큰 차수다. */
    public Optional<HandoverVerification> findCurrent(String tenantId) {
        return jdbc.sql("""
                SELECT * FROM handover_verification WHERE prev_tenant_id = :tenantId
                ORDER BY switched_at IS NOT NULL DESC, verify_round DESC
                LIMIT 1
                """)
                .param("tenantId", tenantId)
                .query(this::toVerification)
                .optional();
    }

    /** 그 지자체에 이미 기록한 검증의 종료 적용 번호가 이것과 다른지 */
    public boolean existsOtherEnd(String tenantId, long endAppliedNo) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM handover_verification
                    WHERE prev_tenant_id = :tenantId AND end_applied_no <> :endAppliedNo)
                """)
                .param("tenantId", tenantId)
                .param("endAppliedNo", endAppliedNo)
                .query(Boolean.class)
                .single();
    }

    public Optional<HandoverVerification> find(HandoverRound round) {
        return jdbc.sql("""
                SELECT * FROM handover_verification
                WHERE prev_tenant_id = :tenantId AND end_applied_no = :endAppliedNo AND verify_round = :verifyRound
                """)
                .param("tenantId", round.prevTenantId())
                .param("endAppliedNo", round.endAppliedNo())
                .param("verifyRound", round.verifyRound())
                .query(this::toVerification)
                .optional();
    }

    /**
     * 확정한 차수를 넣는다. 같은 차수가 이미 있으면 {@code DuplicateKeyException}을 던진다.
     *
     * @param verifiedBy 검증한 담당자의 계정 번호
     */
    public void insert(String tenantId, HandoverVerification verification, String verifiedBy) {
        jdbc.sql("""
                INSERT INTO handover_verification
                    (prev_tenant_id, end_applied_no, verify_round, base_at, source_count, received_count, missing_count,
                     mismatch_count, query_results, verified_at, verified_by, is_passed)
                VALUES (:tenantId, :endAppliedNo, :verifyRound, :baseAt, :sourceCount, :receivedCount, :missingCount,
                        :mismatchCount, CAST(:queryResults AS jsonb), :verifiedAt, :verifiedBy, :isPassed)
                """)
                .param("tenantId", tenantId)
                .param("endAppliedNo", verification.endAppliedNo())
                .param("verifyRound", verification.verifyRound())
                .param("baseAt", verification.baseAt())
                .param("sourceCount", verification.sourceCount())
                .param("receivedCount", verification.receivedCount())
                .param("missingCount", verification.missingCount())
                .param("mismatchCount", verification.mismatchCount())
                .param("queryResults", json.writeValueAsString(verification.queryResults()))
                .param("verifiedAt", verification.verifiedAt())
                .param("verifiedBy", verifiedBy)
                .param("isPassed", verification.isPassed())
                .update();
    }

    /**
     * 이 차수로 조회를 전환한다. 통과하지 못했거나 무효인 차수, 더 큰 차수가 있는 차수면 0이다.
     *
     * <p>무효로 한 적이 있으면 그 뒤에 원본을 읽은 차수여야 한다. 되돌리기 전에 읽은 원본의 검증이 늦게 통과할 수 있다(D-RNT-210).
     */
    public int switchIfLatestPassed(HandoverRound round, OffsetDateTime switchedAt) {
        return jdbc.sql("""
                UPDATE handover_verification v SET switched_at = :switchedAt
                WHERE v.prev_tenant_id = :tenantId AND v.end_applied_no = :endAppliedNo
                  AND v.verify_round = :verifyRound
                  AND v.is_passed AND v.invalidated_at IS NULL AND v.switched_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM handover_verification o
                                  WHERE o.prev_tenant_id = v.prev_tenant_id
                                    AND (o.verify_round > v.verify_round OR o.invalidated_at >= v.base_at))
                """)
                .param("switchedAt", switchedAt)
                .param("tenantId", round.prevTenantId())
                .param("endAppliedNo", round.endAppliedNo())
                .param("verifyRound", round.verifyRound())
                .update();
    }

    /** 통과한 차수를 무효로 하고 전환했으면 되돌린다. 통과하지 못했거나 이미 무효면 0이다. */
    public int invalidateIfPassed(HandoverRound round, OffsetDateTime invalidatedAt) {
        return jdbc.sql("""
                UPDATE handover_verification SET invalidated_at = :invalidatedAt, switched_at = NULL
                WHERE prev_tenant_id = :tenantId AND end_applied_no = :endAppliedNo AND verify_round = :verifyRound
                  AND is_passed AND invalidated_at IS NULL
                """)
                .param("invalidatedAt", invalidatedAt)
                .param("tenantId", round.prevTenantId())
                .param("endAppliedNo", round.endAppliedNo())
                .param("verifyRound", round.verifyRound())
                .update();
    }

    private HandoverVerification toVerification(ResultSet rs, int row) throws SQLException {
        return new HandoverVerification(
                rs.getLong("end_applied_no"),
                rs.getInt("verify_round"),
                rs.getObject("base_at", OffsetDateTime.class),
                rs.getBoolean("is_passed"),
                rs.getObject("verified_at", OffsetDateTime.class),
                rs.getInt("source_count"),
                rs.getInt("received_count"),
                rs.getInt("missing_count"),
                rs.getInt("mismatch_count"),
                Objects.requireNonNull(json.readValue(rs.getString("query_results"), HandoverQueryResults.class)),
                rs.getObject("invalidated_at", OffsetDateTime.class),
                rs.getObject("switched_at", OffsetDateTime.class));
    }
}
