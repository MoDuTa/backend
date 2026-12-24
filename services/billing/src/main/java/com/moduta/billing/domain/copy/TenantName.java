package com.moduta.billing.domain.copy;

import org.jspecify.annotations.Nullable;

/**
 * tenant가 알려 준 한 지자체의 이름(EV-TNT-03, API-TNT-30).
 *
 * @param infoChangeNo 정보 변경 번호
 */
public record TenantName(String tenantId, String name, long infoChangeNo) {

    private static final int MAX_NAME_LENGTH = 100;

    /**
     * tenant가 준 값으로 만든다.
     *
     * @throws IllegalArgumentException 계약과 다른 값일 때
     */
    public static TenantName of(@Nullable String tenantId, @Nullable String name, @Nullable Long infoChangeNo) {
        if (tenantId == null
                || !tenantId.matches("\\d{3}")
                || name == null
                || name.isBlank()
                || name.length() > MAX_NAME_LENGTH
                || infoChangeNo == null
                || infoChangeNo < 1) {
            throw new IllegalArgumentException("지자체의 이름이 계약과 다릅니다: " + tenantId);
        }
        return new TenantName(tenantId, name, infoChangeNo);
    }
}
