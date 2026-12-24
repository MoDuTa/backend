package com.moduta.billing.domain.member;

public interface MemberRepositoryCustom {

    /** 이미 있으면 0 */
    int insertIfAbsent(String userId);
}
