package com.moduta.billing.domain.notice;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** 운영 중지·종료 알림을 요청한 회원(ERD 3.21). 보유자 알림 작업과 발급 뒤 알림이 겹쳐도 한 번만 알린다. */
@Repository
@RequiredArgsConstructor
public class ClosureNoticeSentRepository {

    private final JdbcClient jdbc;

    /** 중지·종료 뒤 발급한 이용권의 주인을 넣는다. 이미 알렸거나 그 적용의 알림 작업이 정리돼 없으면 0 */
    public int insertIssuedIfAbsent(String tenantId, long appliedNo, String userId) {
        return jdbc.sql("""
                INSERT INTO closure_notice_sent (tenant_id, applied_no, user_id, requested_by)
                SELECT tenant_id, applied_no, :userId, 'ISSUE' FROM closure_notice_job
                WHERE tenant_id = :tenantId AND applied_no = :appliedNo
                ON CONFLICT (tenant_id, applied_no, user_id) DO NOTHING
                """)
                .param("tenantId", tenantId)
                .param("appliedNo", appliedNo)
                .param("userId", userId)
                .update();
    }
}
