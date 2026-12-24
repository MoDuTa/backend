package com.moduta.rental.regional.infra.client.policy.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** API-POL-19 응답. 대여가 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PolicySnapshotClientResponse {
    private @Nullable String tenantId;
    private @Nullable Long lastChangeNo;
    private @Nullable Version currentVersion;
    private @Nullable List<Version> plannedVersions;

    /** 정책 버전 하나 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Version {
        private @Nullable String versionId;
        private @Nullable Long changeNo;
        private @Nullable OffsetDateTime effectiveAt;
        private @Nullable Integer chargeUnitMinutes;
        private @Nullable Integer unitFee;
        private @Nullable Integer graceMinutes;
        private @Nullable Integer feeCap;
        private @Nullable Integer theftHours;
        private @Nullable Integer lossHours;
    }
}
