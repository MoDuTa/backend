package com.moduta.rental.central.application.slot;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.domain.fee.RentalFeeStateRepository;
import com.moduta.rental.central.domain.slot.SlotRelease;
import com.moduta.rental.central.domain.slot.SlotReleaseRepository;
import com.moduta.rental.central.domain.slot.UserSlot;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import com.moduta.rental.central.domain.withdrawal.WithdrawalLockRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 4 자리 해제). 자리가 비는 순간에는 막는 요금이 이미 걸려 있게 한 번에 처리한다(D-RNT-125). */
@Service
@RequiredArgsConstructor
public class ReleaseSlot {

    private final UserSlotRepository slots;
    private final SlotReleaseRepository releases;
    private final RentalFeeStateRepository fees;
    private final WithdrawalLockRepository locks;
    private final DatabaseTime databaseTime;

    @Transactional
    public void execute(SlotRelease release) {
        String userId = release.getUserId();
        UserSlot slot = slots.lock(userId);
        // 남기면 탈퇴로 끊은 회원과 대여의 연결이 다시 생긴다(D-RNT-206)
        if (locks.isConfirmed(userId)) {
            return;
        }
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        if (releases.insertIfAbsent(release, slot.isHeldBy(release.getRentRequestId()), now) == 0) {
            return;
        }
        slots.releaseIfHeldUpTo(userId, release.getRentRequestId(), release.getSlotSeq());
        release.firstFee().ifPresent(fee -> fees.registerFirstIfAbsent(fee, now));
    }
}
