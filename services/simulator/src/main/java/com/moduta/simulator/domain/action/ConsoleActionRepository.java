package com.moduta.simulator.domain.action;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** 콘솔 조작 기록(ERD 3.17). 조작과 같은 트랜잭션에서 넣는다. */
@Repository
@RequiredArgsConstructor
public class ConsoleActionRepository {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public void insertAll(List<ConsoleAction> actions) {
        for (ConsoleAction action : actions) {
            jdbc.sql("""
                    INSERT INTO console_action
                        (operator_id, action_type, target_type, target_id, bike_no, detail, acted_at)
                    VALUES (:operatorId, :actionType, :targetType, :targetId, :bikeNo, CAST(:detail AS jsonb), :actedAt)
                    """)
                    .param("operatorId", action.operatorId())
                    .param("actionType", action.actionType().name())
                    .param("targetType", action.targetType().name())
                    .param("targetId", action.targetId())
                    .param("bikeNo", action.bikeNo())
                    .param("detail", json.writeValueAsString(action.detail()))
                    .param("actedAt", action.actedAt())
                    .update();
        }
    }

    /**
     * 최근 조작부터 읽는다(API-SIM-11). null인 조건은 보지 않는다.
     *
     * @param before 앞 쪽의 마지막 조작. 첫 쪽이면 null
     */
    public List<StoredConsoleAction> findRecent(
            @Nullable String bikeNo,
            @Nullable String targetType,
            @Nullable String targetId,
            @Nullable Position before,
            int limit) {
        return jdbc.sql("""
                SELECT action_id, operator_id, action_type, target_type, target_id, bike_no, detail, acted_at
                FROM console_action
                WHERE (CAST(:bikeNo AS text) IS NULL OR bike_no = :bikeNo)
                  AND (CAST(:targetType AS text) IS NULL OR target_type = :targetType)
                  AND (CAST(:targetId AS text) IS NULL OR target_id = :targetId)
                  AND (CAST(:beforeAt AS timestamptz) IS NULL OR (acted_at, action_id) < (:beforeAt, :beforeId))
                ORDER BY acted_at DESC, action_id DESC
                LIMIT :limit
                """)
                .param("bikeNo", bikeNo)
                .param("targetType", targetType)
                .param("targetId", targetId)
                .param("beforeAt", before == null ? null : before.actedAt())
                .param("beforeId", before == null ? null : before.actionId())
                .param("limit", limit)
                .query((rs, row) -> {
                    @Nullable String detail = rs.getString("detail");
                    return new StoredConsoleAction(
                            rs.getLong("action_id"),
                            rs.getString("operator_id"),
                            rs.getString("action_type"),
                            rs.getString("target_type"),
                            rs.getString("target_id"),
                            rs.getString("bike_no"),
                            detail == null ? null : json.readTree(detail),
                            rs.getObject("acted_at", OffsetDateTime.class));
                })
                .list();
    }

    /** 보존 기간이 지난 조작 기록을 지운다. */
    public int deleteActedBefore(OffsetDateTime limit) {
        return jdbc.sql("DELETE FROM console_action WHERE acted_at < :limit")
                .param("limit", limit)
                .update();
    }

    /** 조작 기록의 정렬 위치 */
    public record Position(OffsetDateTime actedAt, long actionId) {}
}
