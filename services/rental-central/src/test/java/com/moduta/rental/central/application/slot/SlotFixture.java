package com.moduta.rental.central.application.slot;

import static com.moduta.rental.central.CentralFixture.REQUEST;
import static com.moduta.rental.central.CentralFixture.REQUESTED_AT;
import static com.moduta.rental.central.CentralFixture.USER;

import com.moduta.rental.central.application.slot.dto.OccupySlotCommand;
import com.moduta.rental.central.application.slot.dto.OccupySlotResult;
import com.moduta.rental.central.application.slot.dto.ReoccupySlotCommand;
import com.moduta.rental.central.application.slot.dto.ReoccupySlotResult;
import com.moduta.rental.central.application.withdrawal.ConfirmWithdrawal;
import com.moduta.rental.central.application.withdrawal.LockWithdrawal;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalCommand;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalResult;
import com.moduta.rental.central.domain.slot.ReleaseReason;
import com.moduta.rental.central.domain.slot.SlotRelease;
import org.jspecify.annotations.Nullable;

/** 자리 시험이 함께 쓰는 호출. 이용자는 모두 {@code USER}다. */
record SlotFixture(
        OccupySlot occupySlot,
        ReoccupySlot reoccupySlot,
        ReleaseSlot releaseSlot,
        LockWithdrawal lockWithdrawal,
        ConfirmWithdrawal confirmWithdrawal) {

    static final String RENT = "001-0193d4e7-1da0-7fa4-a501-f4c7b1632001";
    static final String OTHER_REGION_RENT = "002-0193d4e7-1da0-7fa4-a501-f4c7b1632003";

    OccupySlotResult occupy(String rentRequestId) {
        return occupySlot.execute(OccupySlotCommand.builder()
                .userId(USER)
                .tenantId(rentRequestId.substring(0, 3))
                .rentRequestId(rentRequestId)
                .build());
    }

    ReoccupySlotResult reoccupy(String rentRequestId, int slotSeq) {
        return reoccupySlot.execute(ReoccupySlotCommand.builder()
                .userId(USER)
                .tenantId(rentRequestId.substring(0, 3))
                .rentRequestId(rentRequestId)
                .slotSeq(slotSeq)
                .build());
    }

    /** 대여 종료. 요금이 null이면 아직 확정되지 않은 것이다 */
    void end(String rentRequestId, int slotSeq, @Nullable Integer feeAmount) {
        releaseSlot.execute(release(rentRequestId, slotSeq, ReleaseReason.RENTAL_ENDED)
                .feeRevision(feeAmount == null ? null : 1)
                .feeAmount(feeAmount)
                .build());
    }

    /** 대여 요청 실패 확정 */
    void fail(String rentRequestId, int slotSeq) {
        releaseSlot.execute(
                release(rentRequestId, slotSeq, ReleaseReason.REQUEST_FAILED).build());
    }

    LockWithdrawalResult lockForWithdrawal() {
        return lockWithdrawal.execute(LockWithdrawalCommand.builder()
                .userId(USER)
                .withdrawalRequestId(REQUEST)
                .requestedAt(REQUESTED_AT)
                .build());
    }

    void withdraw() {
        lockForWithdrawal();
        confirmWithdrawal.execute(USER, REQUEST, REQUESTED_AT.plusHours(1));
    }

    private static SlotRelease.SlotReleaseBuilder release(String rentRequestId, int slotSeq, ReleaseReason reason) {
        return SlotRelease.builder()
                .userId(USER)
                .tenantId(rentRequestId.substring(0, 3))
                .rentRequestId(rentRequestId)
                .slotSeq(slotSeq)
                .releaseReason(reason);
    }
}
