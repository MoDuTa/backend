package com.moduta.notification.application.preference;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** F-NTF-01 알림 수신 설정, F-NTF-03 알림 저장 및 전송. 설정과 접속 행이 없는 첫 요청도 계정별로 직렬화한다. */
@Component
@RequiredArgsConstructor
public class LockWebPreference {
    private final JdbcClient jdbc;

    public void execute(String accountId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,4005))")
                .param(accountId)
                .query()
                .singleRow();
    }
}
