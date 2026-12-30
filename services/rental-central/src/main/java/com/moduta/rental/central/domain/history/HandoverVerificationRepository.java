package com.moduta.rental.central.domain.history;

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

    private HandoverVerification toVerification(ResultSet rs, int row) throws SQLException {
        return new HandoverVerification(
                rs.getLong("end_applied_no"),
                rs.getInt("verify_round"),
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
