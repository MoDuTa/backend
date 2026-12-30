package com.moduta.rental.central.application.fee;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.domain.fee.FirstFee;
import com.moduta.rental.central.domain.fee.RentalFeeStateRepository;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import com.moduta.rental.central.domain.withdrawal.WithdrawalLockRepository;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 5). 대여를 끝낼 때 정하지 못해 미뤘던 첫 확정 요금으로 새 대여를 막는다. */
@Service
@RequiredArgsConstructor
public class RegisterFirstFee {

    private final UserSlotRepository slots;
    private final WithdrawalLockRepository locks;
    private final RentalFeeStateRepository fees;
    private final DatabaseTime databaseTime;

    @Transactional
    public void execute(FirstFee fee) {
        // 자리 잡기, 탈퇴 잠금·확정과 차례를 세운다
        slots.lock(fee.userId());
        // 탈퇴 확정 전에 보낸 요금이 늦게 온 것이면 끊은 연결이 다시 생기므로 두지 않는다(D-RNT-206)
        if (!locks.isConfirmed(fee.userId())) {
            fees.registerFirstIfAbsent(fee, databaseTime.now().atOffset(ZoneOffset.UTC));
        }
    }
}
