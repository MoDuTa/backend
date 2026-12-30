package com.moduta.account.application.signup;

import java.sql.Timestamp;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-ACC-24 미완료 가입·만료 자료 정리 중 첫 로그인 전 계정 파기·탈퇴 후 남은 문자 한도 기록 정리 */
@Service
@RequiredArgsConstructor
public class ExpireDetachedChallenges {
    // 한국 날짜가 바뀌어도 직전 60초 이내 요청은 아직 재발급을 막는다.
    static final String EXPIRED = """
            created_at < date_trunc('day',cast(? AS timestamptz),'Asia/Seoul')
            AND created_at <= cast(? AS timestamptz) - interval '60 seconds'
            """;

    private final JdbcClient jdbc;
    private final Clock clock;

    @Transactional
    public void execute() {
        var now = Timestamp.from(clock.instant());
        jdbc.sql("""
                DELETE FROM phone_challenge
                WHERE account_id IS NULL AND binding_hash='' AND invalidated_at IS NOT NULL AND
                """ + EXPIRED).params(now, now).update();
    }
}
