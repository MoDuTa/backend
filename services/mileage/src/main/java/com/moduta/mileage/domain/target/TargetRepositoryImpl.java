package com.moduta.mileage.domain.target;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** F-MIL-04·05·06 tenant_policy 및 station_target 저장소 구현. */
@Repository
@RequiredArgsConstructor
class TargetRepositoryImpl implements TargetRepository {

    private final JdbcClient jdbc;

    @Override
    public boolean upsertTenantPolicyIfNewer(
            String tenantId,
            long policySeq,
            String policyId,
            String modelVersion,
            Instant forecastAt,
            Instant validFrom,
            Instant validTo,
            int stationCount,
            Instant receivedAt) {
        int affected = jdbc.sql("""
                        INSERT INTO tenant_policy (
                            tenant_id, last_policy_seq, policy_id, model_version,
                            forecast_at, valid_from, valid_to, station_count, received_at
                        )
                        VALUES (
                            :tid, :seq, :pid, :ver,
                            :forecastAt, :validFrom, :validTo, :cnt, :receivedAt
                        )
                        ON CONFLICT (tenant_id) DO UPDATE
                        SET last_policy_seq = EXCLUDED.last_policy_seq,
                            policy_id = EXCLUDED.policy_id,
                            model_version = EXCLUDED.model_version,
                            forecast_at = EXCLUDED.forecast_at,
                            valid_from = EXCLUDED.valid_from,
                            valid_to = EXCLUDED.valid_to,
                            station_count = EXCLUDED.station_count,
                            received_at = EXCLUDED.received_at
                        WHERE tenant_policy.last_policy_seq < EXCLUDED.last_policy_seq
                        """)
                .param("tid", tenantId)
                .param("seq", policySeq)
                .param("pid", policyId)
                .param("ver", modelVersion)
                .param("forecastAt", Timestamp.from(forecastAt))
                .param("validFrom", Timestamp.from(validFrom))
                .param("validTo", Timestamp.from(validTo))
                .param("cnt", stationCount)
                .param("receivedAt", Timestamp.from(receivedAt))
                .update();
        return affected == 1;
    }

    @Override
    public Optional<TenantPolicyRow> findTenantPolicy(String tenantId) {
        return jdbc.sql("""
                        SELECT tenant_id, last_policy_seq, policy_id, model_version,
                               forecast_at, valid_from, valid_to, station_count
                        FROM tenant_policy
                        WHERE tenant_id = :tid
                        """)
                .param("tid", tenantId)
                .query(TargetRepositoryImpl::mapTenantPolicy)
                .optional();
    }

    @Override
    public Optional<TenantPolicyRow> lockTenantPolicy(String tenantId) {
        return jdbc.sql("""
                        SELECT tenant_id, last_policy_seq, policy_id, model_version,
                               forecast_at, valid_from, valid_to, station_count
                        FROM tenant_policy
                        WHERE tenant_id = :tid
                        FOR UPDATE
                        """)
                .param("tid", tenantId)
                .query(TargetRepositoryImpl::mapTenantPolicy)
                .optional();
    }

    @Override
    public void insertStationTargetIfAbsent(StationTargetInsert row) {
        jdbc.sql("""
                        INSERT INTO station_target (
                            tenant_id, station_id, policy_id, policy_seq, model_version,
                            valid_from, valid_to, ai_rent_amount, ai_return_amount, rule_id,
                            target_type, expected_rent, expected_return, decide_cause, cause_no, decided_at
                        )
                        VALUES (
                            :tid, :sid, :pid, :pseq, :ver,
                            :validFrom, :validTo, :aiRent, :aiReturn, :ruleId,
                            :targetType, :expRent, :expReturn, :cause, :causeNo, :decidedAt
                        )
                        ON CONFLICT (tenant_id, station_id, policy_seq, decide_cause, cause_no) DO NOTHING
                        """)
                .param("tid", row.tenantId())
                .param("sid", row.stationId())
                .param("pid", row.policyId())
                .param("pseq", row.policySeq())
                .param("ver", row.modelVersion())
                .param("validFrom", Timestamp.from(row.validFrom()))
                .param("validTo", Timestamp.from(row.validTo()))
                .param("aiRent", row.aiRentAmount())
                .param("aiReturn", row.aiReturnAmount())
                .param("ruleId", row.ruleId())
                .param("targetType", row.targetType().name())
                .param("expRent", row.expectedRent())
                .param("expReturn", row.expectedReturn())
                .param("cause", row.decideCause().name())
                .param("causeNo", row.causeNo())
                .param("decidedAt", Timestamp.from(row.decidedAt()))
                .update();
    }

    @Override
    public List<PolicyStationBaseline> findPolicyBaselines(String tenantId, long policySeq) {
        return jdbc.sql("""
                        SELECT station_id, policy_id, policy_seq, model_version,
                               valid_from, valid_to, ai_rent_amount, ai_return_amount, rule_id
                        FROM station_target
                        WHERE tenant_id = :tid
                          AND policy_seq = :pseq
                          AND decide_cause = 'POLICY'
                        ORDER BY station_id ASC
                        """)
                .param("tid", tenantId)
                .param("pseq", policySeq)
                .query(TargetRepositoryImpl::mapPolicyBaseline)
                .list();
    }

    @Override
    public Map<String, StationTargetView> findCurrentValidTargets(
            String tenantId, List<String> stationIds, Instant now) {
        if (stationIds.isEmpty()) {
            return Map.of();
        }
        List<StationTargetView> rows = jdbc.sql("""
                        SELECT DISTINCT ON (station_id)
                               station_id, target_type, expected_rent, expected_return,
                               valid_from, valid_to, decided_at
                        FROM station_target
                        WHERE tenant_id = :tid
                          AND station_id IN (:sids)
                          AND valid_from <= :now
                          AND valid_to > :now
                        ORDER BY station_id, target_seq DESC
                        """)
                .param("tid", tenantId)
                .param("sids", stationIds)
                .param("now", Timestamp.from(now))
                .query(TargetRepositoryImpl::mapTargetView)
                .list();
        Map<String, StationTargetView> result = new HashMap<>(rows.size());
        for (StationTargetView row : rows) {
            result.put(row.stationId(), row);
        }
        return Map.copyOf(result);
    }

    @Override
    public Optional<StationTargetAtTime> findValidTargetAt(String tenantId, String stationId, Instant at) {
        return jdbc.sql("""
                        SELECT target_seq, target_type, ai_rent_amount, ai_return_amount,
                               expected_rent, expected_return, decide_cause
                        FROM station_target
                        WHERE tenant_id = :tid
                          AND station_id = :sid
                          AND valid_from <= :at
                          AND valid_to > :at
                        ORDER BY target_seq DESC
                        LIMIT 1
                        """)
                .param("tid", tenantId)
                .param("sid", stationId)
                .param("at", Timestamp.from(at))
                .query(TargetRepositoryImpl::mapTargetAtTime)
                .optional();
    }

    private static TenantPolicyRow mapTenantPolicy(ResultSet rs, int rowNum) throws SQLException {
        return new TenantPolicyRow(
                rs.getString("tenant_id"),
                rs.getLong("last_policy_seq"),
                rs.getString("policy_id"),
                rs.getString("model_version"),
                rs.getTimestamp("forecast_at").toInstant(),
                rs.getTimestamp("valid_from").toInstant(),
                rs.getTimestamp("valid_to").toInstant(),
                rs.getInt("station_count"));
    }

    private static PolicyStationBaseline mapPolicyBaseline(ResultSet rs, int rowNum) throws SQLException {
        return new PolicyStationBaseline(
                rs.getString("station_id"),
                rs.getString("policy_id"),
                rs.getLong("policy_seq"),
                rs.getString("model_version"),
                rs.getTimestamp("valid_from").toInstant(),
                rs.getTimestamp("valid_to").toInstant(),
                rs.getInt("ai_rent_amount"),
                rs.getInt("ai_return_amount"),
                rs.getString("rule_id"));
    }

    private static StationTargetView mapTargetView(ResultSet rs, int rowNum) throws SQLException {
        return new StationTargetView(
                rs.getString("station_id"),
                TargetType.valueOf(rs.getString("target_type")),
                rs.getInt("expected_rent"),
                rs.getInt("expected_return"),
                rs.getTimestamp("valid_from").toInstant(),
                rs.getTimestamp("valid_to").toInstant(),
                rs.getTimestamp("decided_at").toInstant());
    }

    private static StationTargetAtTime mapTargetAtTime(ResultSet rs, int rowNum) throws SQLException {
        return new StationTargetAtTime(
                rs.getLong("target_seq"),
                TargetType.valueOf(rs.getString("target_type")),
                rs.getInt("ai_rent_amount"),
                rs.getInt("ai_return_amount"),
                rs.getInt("expected_rent"),
                rs.getInt("expected_return"),
                DecideCause.valueOf(rs.getString("decide_cause")));
    }
}
