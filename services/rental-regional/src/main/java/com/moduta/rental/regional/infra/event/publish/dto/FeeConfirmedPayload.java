package com.moduta.rental.regional.infra.event.publish.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-RNT-02 요금 확정·정정 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class FeeConfirmedPayload {
    private final String rentalId;
    private final String rentRequestId;
    /** 탈퇴 확정으로 회원 번호를 지운 대여면 null */
    private final @Nullable String userId;

    private final String passId;
    private final int feeRevision;
    private final int amount;
    private final String endReason;
    private final OffsetDateTime startedAt;
    private final OffsetDateTime endedAt;
    private final @Nullable String returnStationId;

    @JsonProperty("isNoCharge")
    private final boolean noCharge;

    private final @Nullable String correctionCause;
    private final String policyVersion;
}
