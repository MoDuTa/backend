package com.moduta.common.tenant;

import java.time.Instant;

/**
 * 적용이 확정된 현재 상태.
 *
 * @param appliedNo 현재 적용 번호
 * @param flags 이 상태의 판정값 중 서비스가 쓰는 것. rental은 '대여 시작 가능', billing은 '이용권 구매 가능' 하나다
 */
public record AppliedTenantStatus<F>(long appliedNo, TenantStatus status, Instant appliedAt, F flags) {}
