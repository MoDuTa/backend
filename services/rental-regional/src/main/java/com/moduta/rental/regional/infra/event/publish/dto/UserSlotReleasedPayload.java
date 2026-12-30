package com.moduta.rental.regional.infra.event.publish.dto;

import java.time.OffsetDateTime;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** EV-RNT-11 이용자 선점 자리 해제 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class UserSlotReleasedPayload {
    private final String userId;
    private final String rentRequestId;
    private final String releaseReason;
    private final int slotSeq;
    /** 대여 종료이고 요금이 확정됐을 때만 요금과 함께 있다 */
    private final @Nullable Integer feeRevision;

    private final @Nullable Integer feeAmount;
    private final OffsetDateTime releasedAt;
}
