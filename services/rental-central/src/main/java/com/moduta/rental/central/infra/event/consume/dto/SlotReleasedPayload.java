package com.moduta.rental.central.infra.event.consume.dto;

import com.moduta.rental.central.domain.slot.ReleaseReason;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** EV-RNT-11 이용자 선점 자리 해제. 쓰는 필드만 둔다. */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SlotReleasedPayload {
    private @Nullable String userId;
    private @Nullable String rentRequestId;
    private @Nullable ReleaseReason releaseReason;
    private @Nullable Integer slotSeq;
    private @Nullable Integer feeRevision;
    private @Nullable Integer feeAmount;
}
