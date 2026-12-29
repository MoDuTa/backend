package com.moduta.rental.central.application.withdrawal;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.domain.fee.RentalFeeStateRepository;
import com.moduta.rental.central.domain.history.RideHistoryRepository;
import com.moduta.rental.central.domain.slot.SlotReleaseRepository;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import com.moduta.rental.central.domain.withdrawal.WithdrawalLock;
import com.moduta.rental.central.domain.withdrawal.WithdrawalLockRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-27 탈퇴 잠금(탈퇴 완료), F-RNT-34 중앙 이용 내역 반영(E3). 잠금은 그대로 두고 이용 내역, 자리 해제 이력, 요금 기록에서 회원 연결을 끊는다. */
@Service
@RequiredArgsConstructor
public class ConfirmWithdrawal {

    private final UserSlotRepository slots;
    private final WithdrawalLockRepository locks;
    private final RideHistoryRepository rides;
    private final SlotReleaseRepository releases;
    private final RentalFeeStateRepository fees;
    private final DatabaseTime databaseTime;

    /**
     * 탈퇴를 확정한다. 이미 확정한 요청 번호면 아무것도 바꾸지 않는다.
     *
     * @throws IllegalStateException 그 요청 번호로 걸려 있는 잠금이 없을 때. 재시도 뒤 실패 토픽으로 보내 사람이 확인한다(D-RNT-207)
     */
    @Transactional
    public void execute(String userId, String withdrawalRequestId, OffsetDateTime confirmedAt) {
        slots.lock(userId);
        if (locks.closeIfLocked(userId, withdrawalRequestId, WithdrawalLock.Status.CONFIRMED, confirmedAt) == 1) {
            OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
            rides.unlink(userId, now);
            releases.deleteByUser(userId);
            fees.unlink(userId, now);
            return;
        }
        Optional<WithdrawalLock.Status> status =
                locks.find(userId, withdrawalRequestId).map(WithdrawalLock::status);
        if (status.isPresent() && status.get() == WithdrawalLock.Status.CONFIRMED) {
            return;
        }
        throw new IllegalStateException("탈퇴가 확정됐지만 걸려 있는 잠금이 없습니다: 탈퇴 요청 %s, 잠금 %s"
                .formatted(withdrawalRequestId, status.map(Enum::name).orElse("없음")));
    }
}
