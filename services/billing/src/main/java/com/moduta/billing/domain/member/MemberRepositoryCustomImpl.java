package com.moduta.billing.domain.member;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;

@RequiredArgsConstructor
class MemberRepositoryCustomImpl implements MemberRepositoryCustom {

    private final JdbcClient jdbc;

    @Override
    public int insertIfAbsent(String userId) {
        return jdbc.sql("INSERT INTO member (user_id) VALUES (?) ON CONFLICT (user_id) DO NOTHING")
                .param(userId)
                .update();
    }

    @Override
    public void addUnpaidCount(String userId, int change) {
        int updated = jdbc.sql("UPDATE member SET unpaid_count = unpaid_count + :change WHERE user_id = :userId")
                .param("change", change)
                .param("userId", userId)
                .update();
        if (updated != 1) {
            throw new IllegalStateException("미납 건수를 바꿀 회원 행이 없습니다");
        }
    }
}
