package com.moduta.rental.central.application.history;

import com.moduta.rental.central.domain.history.MigratedRide;
import com.moduta.rental.central.domain.history.RideHistoryRepository;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import com.moduta.rental.central.domain.withdrawal.WithdrawalLockRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-34 중앙 이용 내역 반영(3단계). 옮겨 온 과거 대여를 다른 대여와 구분 없이 내역에 넣는다. */
@Service
@RequiredArgsConstructor
public class RecordMigratedRide {

    private final UserSlotRepository slots;
    private final WithdrawalLockRepository locks;
    private final RideHistoryRepository rides;

    @Transactional
    public void execute(MigratedRide ride) {
        // 탈퇴 확정과 차례를 세운다. 탈퇴가 확정된 회원의 것은 넣지 않는다(E3)
        slots.lock(ride.getUserId());
        if (!locks.isConfirmed(ride.getUserId())) {
            rides.insertMigratedIfAbsent(ride);
        }
    }
}
