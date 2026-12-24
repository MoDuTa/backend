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
}
