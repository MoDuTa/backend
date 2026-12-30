package com.moduta.rental.central.application.slot;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.application.slot.dto.OccupySlotCommand;
import com.moduta.rental.central.application.slot.dto.OccupySlotResult;
import com.moduta.rental.central.domain.fee.PendingFee;
import com.moduta.rental.central.domain.fee.RentalFeeStateRepository;
import com.moduta.rental.central.domain.slot.SlotOccupant;
import com.moduta.rental.central.domain.slot.SlotRejectCode;
import com.moduta.rental.central.domain.slot.SlotReleaseRepository;
import com.moduta.rental.central.domain.slot.SlotStatus;
import com.moduta.rental.central.domain.slot.UserSlot;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 2 자리 잡기).
 *
 * <p>자리를 잠근 다음 문장에서 해제 기록과 요금을 읽는다. 잠금을 기다리는 동안 커밋된 해제를 놓치지 않으려는 것이다(D-RNT-211).
 */
@Service
@RequiredArgsConstructor
public class OccupySlot {

    private final UserSlotRepository slots;
    private final SlotReleaseRepository releases;
    private final RentalFeeStateRepository fees;
    private final DatabaseTime databaseTime;

    @Transactional
    public OccupySlotResult execute(OccupySlotCommand command) {
        String userId = command.getUserId();
        String rentRequestId = command.getRentRequestId();
        UserSlot slot = slots.lock(userId);
        SlotOccupant occupant = slot.occupant();
        if (occupant != null && slot.isHeldBy(rentRequestId)) {
            return OccupySlotResult.taken(occupant.occupiedAt());
        }
        // 거절 사유가 겹치면 이 순서로 하나만 답한다(D-RNT-220)
        if (releases.exists(rentRequestId)) {
            return OccupySlotResult.rejected(SlotRejectCode.ALREADY_RELEASED);
        }
        if (occupant != null) {
            return OccupySlotResult.occupiedBy(occupant);
        }
        if (slot.status() == SlotStatus.WITHDRAW_LOCKED) {
            return OccupySlotResult.rejected(SlotRejectCode.WITHDRAW_LOCKED);
        }
        Optional<PendingFee> pendingFee = fees.findOldestBlocking(userId);
        if (pendingFee.isPresent()) {
            return OccupySlotResult.blockedBy(pendingFee.get());
        }

        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        slots.occupyIfEmpty(userId, new SlotOccupant(command.getTenantId(), rentRequestId, now));
        return OccupySlotResult.taken(now);
    }
}
