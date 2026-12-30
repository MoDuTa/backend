package com.moduta.rental.central.application.slot;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.application.slot.dto.ReoccupySlotCommand;
import com.moduta.rental.central.application.slot.dto.ReoccupySlotResult;
import com.moduta.rental.central.domain.slot.SlotOccupant;
import com.moduta.rental.central.domain.slot.SlotRejectCode;
import com.moduta.rental.central.domain.slot.SlotReleaseRepository;
import com.moduta.rental.central.domain.slot.SlotStatus;
import com.moduta.rental.central.domain.slot.UserSlot;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 3 자리 다시 잡기). 이미 열린 자전거의 대여를 기록하는 것이라 반영 대기 요금은 보지 않는다. */
@Service
@RequiredArgsConstructor
public class ReoccupySlot {

    private final UserSlotRepository slots;
    private final SlotReleaseRepository releases;
    private final DatabaseTime databaseTime;

    @Transactional
    public ReoccupySlotResult execute(ReoccupySlotCommand command) {
        String userId = command.getUserId();
        String rentRequestId = command.getRentRequestId();
        int slotSeq = command.getSlotSeq();
        UserSlot slot = slots.lock(userId);
        // 채우면 이미 처리한 해제가 이 자리를 다시 비울 수 없다(E8)
        if (releases.existsNotEarlier(rentRequestId, slotSeq)) {
            return ReoccupySlotResult.rejected(SlotRejectCode.ALREADY_RELEASED);
        }
        SlotOccupant occupant = slot.occupant();
        if (occupant != null && !slot.isHeldBy(rentRequestId)) {
            return ReoccupySlotResult.occupiedBy(occupant);
        }
        if (slot.status() == SlotStatus.WITHDRAW_LOCKED) {
            return ReoccupySlotResult.rejected(SlotRejectCode.WITHDRAW_LOCKED);
        }

        slots.reoccupyIfEmptyOrHeld(
                userId,
                new SlotOccupant(
                        command.getTenantId(), rentRequestId, databaseTime.now().atOffset(ZoneOffset.UTC)),
                slotSeq);
        return ReoccupySlotResult.taken();
    }
}
