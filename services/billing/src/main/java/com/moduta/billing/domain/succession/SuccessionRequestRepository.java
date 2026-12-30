package com.moduta.billing.domain.succession;

import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 이용권 승계 요청(ERD 3.7). 저장과 발급은 F-BIL-23이 생길 때 더한다. */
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
}
