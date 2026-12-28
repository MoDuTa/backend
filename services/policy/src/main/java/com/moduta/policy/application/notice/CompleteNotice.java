package com.moduta.policy.application.notice;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-POL-05·07·08·16 공지 완료 확인. DONE과 IGNORED 모두 해당 작업의 최초 처리 시각만 남긴다. */
@Service
@RequiredArgsConstructor
public class CompleteNotice {
    private final JdbcClient jdbc;

    public record Command(
            String reservationId, String versionId, long changeNo, String action, OffsetDateTime processedAt) {}

    @Transactional
    public void execute(Command reply) {
        // EV-NTF-01의 선택 항목인 tenantId 대신 원장에 저장된 예약의 관할을 사용한다.
        jdbc.sql("""
                UPDATE notice_dispatch n SET completed_at = :processed, next_attempt_at = NULL
                FROM reservation_scope s
                WHERE n.reservation_id = :reservation AND n.version_id = :version
                  AND n.change_no = :number AND n.action = :action AND n.completed_at IS NULL
                  AND s.reservation_id = n.reservation_id AND s.tenant_id IS NOT DISTINCT FROM n.tenant_id
                """)
                .param("processed", reply.processedAt())
                .param("reservation", reply.reservationId())
                .param("version", reply.versionId())
                .param("number", reply.changeNo())
                .param("action", reply.action())
                .update();
    }
}
