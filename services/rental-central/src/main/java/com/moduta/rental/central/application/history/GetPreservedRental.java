package com.moduta.rental.central.application.history;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.rental.central.application.history.dto.GetPreservedRentalResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.handover.HandoverVerificationRepository;
import com.moduta.rental.central.domain.history.RideHistory;
import com.moduta.rental.central.domain.history.RideHistoryQueryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-12 대여·반납 내역 조회(조회 전환 후 상세). 보존한 차수별 요금과 신고 결과를 붙인다. */
@Service
@RequiredArgsConstructor
public class GetPreservedRental {

    private final RideHistoryQueryRepository rides;
    private final HandoverVerificationRepository verifications;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GetPreservedRentalResult execute(TenantId tenantId, String rideId) {
        // 전환 전에는 없는 번호에도 '전환 전'으로 답한다(D-RNT-163)
        if (!verifications.isSwitched(tenantId.value())) {
            throw new BusinessException(RentalErrorCode.RNT_DETAIL_NOT_SWITCHED);
        }
        RideHistory ride = rides.findPreserved(tenantId.value(), rideId)
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_RIDE_NOT_FOUND));
        return new GetPreservedRentalResult(ride, rides.findFees(rideId), rides.findReports(rideId));
    }
}
