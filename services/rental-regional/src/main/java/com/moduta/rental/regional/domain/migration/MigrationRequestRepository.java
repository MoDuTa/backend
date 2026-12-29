package com.moduta.rental.regional.domain.migration;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 반영 요청 번호별 확정 결과(ERD 3.34). */
@Repository
@RequiredArgsConstructor
public class MigrationRequestRepository {

    private final JdbcClient jdbc;

    public List<MigrationRequest> findAll(Collection<String> reflectRequestIds) {
        return jdbc.sql("SELECT * FROM migration_request WHERE reflect_request_id = ANY(:ids)")
                .param("ids", reflectRequestIds.toArray(String[]::new))
                .query((rs, row) -> {
                    @Nullable String rejectReason = rs.getString("reject_reason");
                    return new MigrationRequest(
                            rs.getString("reflect_request_id"),
                            MigrationOutcome.valueOf(rs.getString("outcome")),
                            rs.getString("history_id"),
                            rejectReason == null ? null : MigrationRejectReason.valueOf(rejectReason),
                            rs.getString("content_hash"));
                })
                .list();
    }

    /** 이력 번호별로 그 이관 대여를 처음 저장한 반영 요청 번호 */
    public Map<String, String> findFirstRequestIds(Collection<String> historyIds) {
        Map<String, String> firstIds = new HashMap<>();
        jdbc.sql("""
                SELECT history_id, reflect_request_id FROM migration_request
                WHERE history_id = ANY(:historyIds) AND outcome = 'SAVED'
                """).param("historyIds", historyIds.toArray(String[]::new)).query(rs -> {
            firstIds.put(rs.getString("history_id"), rs.getString("reflect_request_id"));
        });
        return firstIds;
    }

    /** 확정한 결과를 남긴다. 같은 번호의 다른 요청이 먼저 남겼으면 0이다. */
    public int insertIfAbsent(MigrationRequest request, OffsetDateTime receivedAt) {
        MigrationRejectReason rejectReason = request.rejectReason();
        return jdbc.sql("""
                INSERT INTO migration_request
                    (reflect_request_id, outcome, history_id, reject_reason, content_hash, received_at)
                VALUES (:requestId, :outcome, :historyId, :rejectReason, :contentHash, :receivedAt)
                ON CONFLICT (reflect_request_id) DO NOTHING
                """)
                .param("requestId", request.reflectRequestId())
                .param("outcome", request.outcome().name())
                .param("historyId", request.historyId())
                .param("rejectReason", rejectReason == null ? null : rejectReason.name())
                .param("contentHash", request.contentHash())
                .param("receivedAt", receivedAt)
                .update();
    }
}
