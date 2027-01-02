package com.moduta.billing.domain.notice;

import java.util.List;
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

    /**
     * 알림 작업이 찾은 보유자를 넣고, 새로 넣은 회원만 돌려준다. 발급하며 이미 알린 회원은 빠진다.
     *
     * @param userIds 겹쳐 도는 쪽과 서로 기다리지 않게 회원 번호 순서로 넘긴다
     */
    public List<String> insertHoldersIfAbsent(String tenantId, long appliedNo, List<String> userIds) {
        return jdbc.sql("""
                INSERT INTO closure_notice_sent (tenant_id, applied_no, user_id, requested_by)
                SELECT :tenantId, :appliedNo, holder.user_id, 'JOB'
                FROM unnest(CAST(:userIds AS varchar[])) WITH ORDINALITY AS holder(user_id, seq)
                ORDER BY holder.seq
                ON CONFLICT (tenant_id, applied_no, user_id) DO NOTHING
                RETURNING user_id
                """)
                .param("tenantId", tenantId)
                .param("appliedNo", appliedNo)
                .param("userIds", userIds.toArray(String[]::new))
                .query(String.class)
                .list();
    }
}
