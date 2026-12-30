package com.moduta.billing.domain.member;

public interface MemberRepositoryCustom {

    /** 이미 있으면 0 */
    int insertIfAbsent(String userId);

    /** 미납을 등록하거나 납부한 만큼 전국 미납 건수를 바꾼다. 같은 트랜잭션에서 미납도 바꾸고, 회원 행을 먼저 잡는다. */
    void addUnpaidCount(String userId, int change);
}
