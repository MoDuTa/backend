package com.moduta.billing.infra.event.consume.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-RNT-02 요금 확정·정정. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class FeeConfirmedPayload {
    private @Nullable String rentalId;
    private @Nullable String rentRequestId;

    /** 탈퇴가 확정된 회원의 대여면 null */
    private @Nullable String userId;

    private @Nullable String passId;
    private @Nullable Long feeRevision;
    private @Nullable Integer amount;
    private @Nullable String endReason;
    private @Nullable OffsetDateTime startedAt;

    @JsonProperty("isNoCharge")
    private @Nullable Boolean noCharge;

    /** 차수 2 이상에만 있다 */
    private @Nullable String correctionCause;
}
