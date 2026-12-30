package com.moduta.rental.central.application.withdrawal;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalCommand;
import com.moduta.rental.central.application.withdrawal.dto.LockWithdrawalResult;
import com.moduta.rental.central.domain.fee.RentalFeeStateRepository;
import com.moduta.rental.central.domain.slot.SlotStatus;
import com.moduta.rental.central.domain.slot.UserSlot;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import com.moduta.rental.central.domain.withdrawal.LockRejectCode;
import com.moduta.rental.central.domain.withdrawal.WithdrawalLock;
import com.moduta.rental.central.domain.withdrawal.WithdrawalLockRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-27 탈퇴 잠금(잠금). 진행 중인 대여 요청·대여와 반영 대기 요금이 없을 때만 새 대여를 막는다. */
@Service
@RequiredArgsConstructor
public class LockWithdrawal {

    private final UserSlotRepository slots;
    private final WithdrawalLockRepository locks;
    private final RentalFeeStateRepository fees;
    private final DatabaseTime databaseTime;

    @Transactional
    public LockWithdrawalResult execute(LockWithdrawalCommand command) {
        String userId = command.getUserId();
        String requestId = command.getWithdrawalRequestId();
        UserSlot slot = slots.lock(userId);

        Optional<WithdrawalLock> saved = locks.find(userId, requestId);
        if (saved.isPresent()) {
            WithdrawalLock lock = saved.get();
            return lock.status() == WithdrawalLock.Status.RELEASED
                    ? LockWithdrawalResult.rejected(LockRejectCode.ALREADY_RELEASED)
                    : LockWithdrawalResult.locked(lock.recordedAt());
        }
        if (locks.existsNotEarlier(userId, command.getRequestedAt())) {
            return LockWithdrawalResult.rejected(LockRejectCode.ALREADY_RELEASED);
        }
        if (slot.status() == SlotStatus.OCCUPIED) {
            return LockWithdrawalResult.rejected(LockRejectCode.RENTAL_IN_PROGRESS);
        }
        if (fees.existsBlocking(userId)) {
            return LockWithdrawalResult.rejected(LockRejectCode.FEE_PENDING);
        }

        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        // 새 접수가 왔으면 앞 탈퇴 요청은 끝난 것이다(D-RNT-205)
        locks.releaseAllLocked(userId, now);
        locks.insertLocked(userId, requestId, command.getRequestedAt(), now);
        slots.lockForWithdrawalIfNotOccupied(userId, requestId, command.getRequestedAt());
        return LockWithdrawalResult.locked(now);
    }
}
