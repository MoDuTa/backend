package com.moduta.billing.infra.event.consume.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-TNT-03 지자체 이름 등 기본 정보 변경. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TenantInfoChangedPayload {
    private @Nullable String tenantId;
    private @Nullable String tenantName;
    private @Nullable Long infoChangeNo;
}
