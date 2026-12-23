package com.moduta.rental.regional.infra.event.consume.dto;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-POL-03 지자체 정책 예약 취소. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LocalPolicyCanceledPayload {
    private @Nullable String tenantId;
    private @Nullable Long changeNo;
    private @Nullable String versionId;
}
