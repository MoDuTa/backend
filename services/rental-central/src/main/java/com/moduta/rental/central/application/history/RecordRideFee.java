package com.moduta.rental.central.application.history;

import com.moduta.rental.central.domain.history.RideFee;
import com.moduta.rental.central.domain.history.RideHistoryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-34 중앙 이용 내역 반영(2단계). 더 큰 차수의 확정 요금과 종료 내용으로 바꾼다. */
@Service
@RequiredArgsConstructor
public class RecordRideFee {

    private final RideHistoryRepository rides;

    @Transactional
    public void execute(RideFee fee) {
        rides.saveFeeIfNewer(fee);
    }
}
