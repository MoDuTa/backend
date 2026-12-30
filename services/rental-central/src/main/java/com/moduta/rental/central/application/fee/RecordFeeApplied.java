package com.moduta.rental.central.application.fee;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.domain.fee.RentalFeeStateRepository;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-33 이용자 선점 자리와 반영 대기 요금 제공(쓰임 6 요금 처리 결과). billing이 어느 차수든 반영했으면 그 대여의 막기를 푼다. */
@Service
@RequiredArgsConstructor
public class RecordFeeApplied {

    private final RentalFeeStateRepository fees;
    private final DatabaseTime databaseTime;

    @Transactional
    public void execute(String rentalId, String tenantId, int appliedRevision) {
        fees.saveApplied(rentalId, tenantId, appliedRevision, databaseTime.now().atOffset(ZoneOffset.UTC));
    }
}
