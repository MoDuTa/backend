package com.moduta.policy.application.consent;

import java.time.OffsetDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-POL-15 탈퇴 회원 이력 정리와 만료 파기. 탈퇴 확정만 반영하고 동의 원본은 변경하지 않는다. */
@Service
@RequiredArgsConstructor
public class BlockWithdrawnConsent {
    private final JdbcClient jdbc;

    @Transactional
    public void execute(String accountId, String withdrawalId, OffsetDateTime confirmedAt) {
        ConsentLocks.lockWithdrawal(jdbc, accountId, withdrawalId);
        // 기존 정리 건은 파기 뒤에도 회원 대조값이 남는다. 이벤트 번호가 바뀌어도 최초 원본과 비교한다.
        var matches = jdbc.sql("""
                SELECT withdrawal_id=:id AND block_key=member_guard_key(:member) AND confirmed_at=:at
                FROM withdrawal_block WHERE withdrawal_id=:id OR block_key=member_guard_key(:member)
                UNION ALL
                SELECT withdrawal_id=:id AND block_key=member_guard_key(:member) AND confirmed_at=:at
                FROM withdrawal_cleanup WHERE withdrawal_id=:id OR block_key=member_guard_key(:member)
                """)
                .param("id", withdrawalId)
                .param("member", accountId)
                .param("at", confirmedAt)
                .query(Boolean.class)
                .list();
        if (matches.contains(false)) {
            // 처리 이력도 함께 롤백한다. 공통 재시도와 실패 토픽에서 원본 확인 전까지 덮어쓰지 않는다.
            throw new IllegalStateException("EV-ACC-04 탈퇴 확정 불일치. Account 최초 확정 원본 대조 필요");
        }
        if (!matches.isEmpty()) return;
        jdbc.sql("""
                INSERT INTO withdrawal_block(withdrawal_id,block_key,confirmed_at)
                VALUES (?,member_guard_key(?),?)
                """).params(withdrawalId, accountId, confirmedAt).update();
    }
}
