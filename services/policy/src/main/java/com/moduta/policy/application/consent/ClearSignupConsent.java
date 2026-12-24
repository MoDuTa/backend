package com.moduta.policy.application.consent;

import com.moduta.common.core.log.LogContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-POL-12 미완료 가입 동의 정리. 동의 기록보다 먼저 온 정리 요청도 같은 신청의 재기록을 막는다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ClearSignupConsent {
    private final JdbcClient jdbc;

    public record Command(String accountId, String signupRequestId, String flowType, String reason) {}

    private record Request(String accountId, String status) {}

    @Transactional
    public void execute(Command command) {
        var account = command.accountId();
        var request = command.signupRequestId();
        LogContext.businessId(request);
        ConsentLocks.lock(jdbc, account, request);
        var saved = jdbc.sql("SELECT account_id,status FROM consent_request WHERE signup_request_id=? FOR UPDATE")
                .param(request)
                .query((rs, n) -> new Request(rs.getString("account_id"), rs.getString("status")))
                .optional();
        if (saved.isEmpty()) {
            // 이미 탈퇴 정리가 끝난 회원의 식별값을 늦은 신청 정리로 다시 만들지 않는다.
            jdbc.sql("""
                    INSERT INTO consent_request(signup_request_id, account_id, status, cleared_at)
                    SELECT ?, ?, 'CLEARED', clock_timestamp()
                    WHERE NOT EXISTS (SELECT FROM withdrawal_cleanup WHERE block_key=member_guard_key(?))
                    """).params(request, account, account).update();
        } else {
            var existing = saved.get();
            if (!account.equals(existing.accountId())) {
                log.warn("미완료 가입 동의 정리 요청의 회원이 일치하지 않습니다. {} {}", command.flowType(), command.reason());
                return;
            }
            if ("CLEARED".equals(existing.status())) return;
            jdbc.sql("DELETE FROM consent_choice WHERE signup_request_id=?")
                    .param(request)
                    .update();
            jdbc.sql("""
                    UPDATE consent_request SET status='CLEARED', cleared_at=clock_timestamp(),
                        presentation_id=NULL, input_hash=NULL, agreed_at=NULL
                    WHERE signup_request_id=? AND account_id=? AND status='RECORDED'
                    """).params(request, account).update();
        }
        log.info("미완료 가입 동의 정리 요청을 처리했습니다. {} {}", command.flowType(), command.reason());
    }
}
