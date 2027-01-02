package com.moduta.billing.domain.succession;

/**
 * 승계 대기를 발급할 수 있게 된 회원과 지자체.
 *
 * @param successionId 가장 먼저 받은 승계 대기의 저장 번호
 */
public record IssuableSuccession(String userId, String tenantId, String successionId) {}
