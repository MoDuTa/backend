package com.moduta.billing.domain.member;

/** 같은 회원의 서로 다른 탈퇴 시도를 구별한다(D-BIL-07). */
public record WithdrawalLockId(String userId, String withdrawalRequestId) {}
