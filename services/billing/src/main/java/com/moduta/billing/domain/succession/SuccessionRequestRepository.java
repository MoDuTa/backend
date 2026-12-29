package com.moduta.billing.domain.succession;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 이용권 승계 요청(ERD 3.7). 지금은 내 이용권 목록에 보일 것만 읽는다. */
@Repository
@RequiredArgsConstructor
public class SuccessionRequestRepository {

    private final JdbcClient jdbc;

    /** 승계 대기를 발급할 순서대로 읽는다. 지자체를 정하지 않으면 전국이다. */
    public List<SuccessionWaiting> findWaiting(String userId, @Nullable String tenantId) {
        return jdbc.sql("""
                SELECT succession_id, tenant_id, product_name, ride_minutes, valid_days, received_at, source_expires_at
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
}
