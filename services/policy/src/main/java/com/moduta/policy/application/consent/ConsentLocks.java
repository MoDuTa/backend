package com.moduta.policy.application.consent;

import org.springframework.jdbc.core.simple.JdbcClient;

/** 동의 기록과 정리가 교차하지 않도록 회원, 신청 순서로 트랜잭션 잠금을 잡는다. */
final class ConsentLocks {
    private ConsentLocks() {}

    static boolean blocked(JdbcClient jdbc, String accountId) {
        return jdbc.sql("SELECT consent_blocked(?)")
                .param(accountId)
                .query(Boolean.class)
                .single();
    }

    static void lockWithdrawal(JdbcClient jdbc, String accountId, String withdrawalId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,3001))")
                .param(accountId)
                .query()
                .singleRow();
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?,3003))")
                .param(withdrawalId)
                .query()
                .singleRow();
    }

    static void lock(JdbcClient jdbc, String accountId, String signupRequestId) {
        jdbc.sql(
                        "SELECT pg_advisory_xact_lock(hashtextextended(?,3001)),pg_advisory_xact_lock(hashtextextended(?,3002))")
                .params(accountId, signupRequestId)
                .query()
                .singleRow();
    }
}
