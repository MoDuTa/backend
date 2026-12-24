package com.moduta.rental.regional.infra.event.consume.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-POL-01 지자체 운영 정책 버전 전달. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LocalPolicyChangedPayload {
    private @Nullable String tenantId;
    private @Nullable Long changeNo;
    private @Nullable String versionId;
    private @Nullable OffsetDateTime effectiveAt;
    private @Nullable Integer chargeUnitMinutes;
    private @Nullable Integer unitFee;
    private @Nullable Integer graceMinutes;
    private @Nullable Integer feeCap;
    private @Nullable Integer theftHours;
    private @Nullable Integer lossHours;
}
