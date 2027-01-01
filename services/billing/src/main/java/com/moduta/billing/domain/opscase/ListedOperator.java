package com.moduta.billing.domain.opscase;

import org.jspecify.annotations.Nullable;

/**
 * account의 청구 담당자 상태 목록에 있는 한 계정(API-ACC-64).
 *
 * @param state 받은 상태나 버전이 계약과 다르면 null. 반영하지는 못해도 목록에 있으므로 없어진 계정은 아니다
 */
public record ListedOperator(String accountId, @Nullable OperatorState state) {}
