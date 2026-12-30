package com.moduta.billing.domain.pass;

/** 이용권의 회원과 지자체. 발급한 뒤 바뀌지 않는다. */
public record PassOwner(String userId, String tenantId) {}
