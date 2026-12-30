package com.moduta.rental.central.application.history;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.domain.history.EndedRide;
import com.moduta.rental.central.domain.history.RideHistoryRepository;
import com.moduta.rental.central.domain.slot.UserSlotRepository;
import com.moduta.rental.central.domain.withdrawal.WithdrawalLockRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-34 중앙 이용 내역 반영(1단계). 끝난 대여를 이용자의 내역 한 건으로 남긴다. */
@Service
@RequiredArgsConstructor
public class RecordRideEnd {

    private final UserSlotRepository slots;
    private final WithdrawalLockRepository locks;
    private final RideHistoryRepository rides;
    private final DatabaseTime databaseTime;

    @Transactional
    public void execute(EndedRide ride) {
        // 탈퇴 확정과 차례를 세운다. 잠그지 않으면 함께 온 탈퇴 확정이 이 행을 못 봐 회원 번호가 남는다
        slots.lock(ride.getUserId());
        @Nullable
        OffsetDateTime unlinkedAt =
                locks.isConfirmed(ride.getUserId()) ? databaseTime.now().atOffset(ZoneOffset.UTC) : null;
        rides.saveEndedIfNew(ride, unlinkedAt);
    }
}
