package com.moduta.billing.domain.pass;

/**
 * 한 지자체의 이용권을 가진 회원.
 *
 * @param passId 여러 장이면 대여에 먼저 쓸 이용권(D-BIL-59)
 */
public record TenantPassHolder(String userId, String passId) {}
