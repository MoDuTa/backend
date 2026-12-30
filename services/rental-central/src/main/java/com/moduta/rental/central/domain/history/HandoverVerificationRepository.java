package com.moduta.rental.central.domain.history;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 철거 전 상세 인수의 검증 기록(ERD 3.43) */
@Repository
@RequiredArgsConstructor
public class HandoverVerificationRepository {

    private final JdbcClient jdbc;

    /** 그 지자체의 상세 조회처를 중앙으로 전환했는지. 되돌리면 전환 시각이 비워진다. */
    public boolean isSwitched(String tenantId) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM handover_verification WHERE prev_tenant_id = :tenantId AND switched_at IS NOT NULL)
                """).param("tenantId", tenantId).query(Boolean.class).single();
    }
}
