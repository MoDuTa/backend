package com.moduta.rental.central.application.withdrawal;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import com.moduta.rental.central.domain.withdrawal.WithdrawalLock;
import com.moduta.rental.central.domain.withdrawal.WithdrawalLockRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-27 탈퇴 잠금(해제). 탈퇴가 취소된 요청 번호의 잠금만 푼다. */
@Service
@RequiredArgsConstructor
public class ReleaseWithdrawal {

    private final UserSlotRepository slots;
    private final WithdrawalLockRepository locks;
    private final DatabaseTime databaseTime;

    @Transactional
    public void execute(String userId, String withdrawalRequestId) {
        slots.lock(userId);
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        if (locks.closeIfLocked(userId, withdrawalRequestId, WithdrawalLock.Status.RELEASED, now) == 1) {
            slots.releaseIfLockedBy(userId, withdrawalRequestId);
            return;
        }
        // 해제가 잠금보다 먼저 왔으면 번호를 남겨 늦게 온 잠금을 거절한다. 이미 끝난 번호면 바뀌는 것이 없다
        locks.insertReleasedIfAbsent(userId, withdrawalRequestId, now);
    }
}
