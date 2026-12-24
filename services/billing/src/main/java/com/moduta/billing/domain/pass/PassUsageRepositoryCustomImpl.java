package com.moduta.billing.domain.pass;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class PassUsageRepositoryCustomImpl implements PassUsageRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public int insertIfAbsent(PassUsage usage) {
        return jdbc.sql("""
                INSERT INTO pass_usage (rent_request_id, pass_id, user_id, tenant_id, status, marked_at)
                VALUES (:rentRequestId, :passId, :userId, :tenantId, :status, :markedAt)
                ON CONFLICT (rent_request_id) DO NOTHING
                """)
                .param("rentRequestId", usage.getRentRequestId())
                .param("passId", usage.getPassId())
                .param("userId", usage.getUserId())
                .param("tenantId", usage.getTenantId())
                .param("status", usage.getStatus().name())
                .param("markedAt", usage.getMarkedAt())
                .update();
    }
}
