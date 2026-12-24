package com.moduta.billing.domain.notice;

import com.moduta.common.tenant.TenantStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 운영 중지·종료 한 번에 대한 보유자 알림 작업(ERD 3.20). */
@Repository
@RequiredArgsConstructor
public class ClosureNoticeJobRepository {

    private final JdbcClient jdbc;

    /** 지자체의 적용 번호마다 한 건만 저장한다. 0이면 이미 있다. */
    public int insertIfAbsent(String tenantId, long appliedNo, TenantStatus noticeStatus) {
        return jdbc.sql("""
                INSERT INTO closure_notice_job (tenant_id, applied_no, notice_status) VALUES (:tenantId, :appliedNo, :status)
                ON CONFLICT (tenant_id, applied_no) DO NOTHING
                """)
                .param("tenantId", tenantId)
                .param("appliedNo", appliedNo)
                .param("status", noticeStatus.name())
                .update();
    }
}
