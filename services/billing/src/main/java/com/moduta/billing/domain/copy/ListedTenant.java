package com.moduta.billing.domain.copy;

import org.jspecify.annotations.Nullable;

/**
 * tenant의 지자체 목록에 있는 한 지자체(API-TNT-30).
 *
 * @param name 받은 이름이 계약과 다르면 null. 이름을 못 읽어도 상태는 맞춘다
 */
public record ListedTenant(String tenantId, @Nullable TenantName name) {}
