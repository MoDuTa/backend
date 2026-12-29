package com.moduta.account.application.signup;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-24 만료 자료 정리 중 F-ACC-06 시민 비밀번호 재설정과 F-ACC-36 시민 아이디 찾기의 미확인 문자 원문 파기 */
@Service
@RequiredArgsConstructor
public class ExpireLookupChallenges {
    private final JdbcClient jdbc;

    @Transactional
    public void execute() {
        jdbc.sql("""
            UPDATE phone_challenge SET invalidated_at=clock_timestamp(),message_cipher=NULL
            WHERE purpose IN ('FIND_ID','RESET') AND expires_at<=statement_timestamp() AND message_cipher IS NOT NULL
              AND invalidated_at IS NULL AND used_at IS NULL
            """).update();
    }
}
