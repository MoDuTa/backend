package com.moduta.rental.central.domain.slot;

import com.moduta.rental.central.domain.fee.FirstFee;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;

/** 지역 rental이 보낸 자리 해제 */
@Getter
@Builder
@AllArgsConstructor(access = AccessLevel.PRIVATE)
public class SlotRelease {
    private final String rentRequestId;
    /** 해제의 자리 차수. 이 차수까지 잡은 자리를 비운다(D-RNT-211) */
    private final int slotSeq;

    private final String userId;
    private final String tenantId;
    private final ReleaseReason releaseReason;
    /** 대여 종료의 확정 차수. 요금이 아직 확정되지 않았거나 대여 종료가 아니면 없다 */
    private final @Nullable Integer feeRevision;

    private final @Nullable Integer feeAmount;

    /** 새 대여를 막을지 볼 첫 확정 요금 */
    public Optional<FirstFee> firstFee() {
        return feeRevision == null || feeAmount == null || feeRevision != FirstFee.REVISION
                ? Optional.empty()
                : Optional.of(new FirstFee(rentRequestId, tenantId, userId, feeAmount));
    }
}
