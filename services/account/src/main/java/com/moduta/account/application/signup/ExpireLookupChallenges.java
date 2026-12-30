package com.moduta.account.application.signup;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-24 만료 자료 정리 중 F-ACC-06 시민 비밀번호 재설정, F-ACC-30 이관 회원 첫 로그인, F-ACC-32 시민 전화번호 변경, F-ACC-33 시민 계정 복구, F-ACC-36 시민 아이디 찾기의 문자·확인값 정리 */
@Service
@RequiredArgsConstructor
public class ExpireLookupChallenges {
    private final JdbcClient jdbc;

    @Transactional
    public void execute() {
        jdbc.sql("""
            UPDATE phone_challenge SET invalidated_at=clock_timestamp(),message_cipher=NULL
            WHERE purpose IN ('FIND_ID','RESET','FIRST_LOGIN','CHANGE','RECOVERY') AND expires_at<=statement_timestamp() AND message_cipher IS NOT NULL
              AND invalidated_at IS NULL AND used_at IS NULL
            """).update();
        jdbc.sql("""
            UPDATE signup_proof SET status='INVALID',pending_cipher=NULL
            WHERE proof_type='FIRST_LOGIN' AND status IN ('ISSUED','IN_USE') AND expires_at<=statement_timestamp()
            """).update();
    }
}
