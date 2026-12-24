package com.moduta.rental.regional.infra.event.consume.dto;

import java.time.OffsetDateTime;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-BIK-01 자전거 자산 변경 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BikeAssetChangedPayload {
    private @Nullable String bikeNo;
    private @Nullable String tenantId;
    private @Nullable Long bikeVersion;
    private @Nullable String operationStatus;
    private @Nullable String currentPublicKey;
    private @Nullable String previousPublicKey;
    private @Nullable OffsetDateTime previousKeyExpiresAt;
    private @Nullable List<@Nullable Reason> reasons;

    /** 사유·근거별 반영 순번 */
    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class Reason {
        private @Nullable String reasonType;
        private @Nullable String basisId;
        private @Nullable Long appliedSeq;
        private @Nullable Boolean active;
    }
}
