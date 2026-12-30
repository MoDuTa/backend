package com.moduta.rental.central.application.history;

import com.moduta.common.core.deployment.TenantId;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.central.application.history.dto.GetMyRideResult;
import com.moduta.rental.central.domain.RentalErrorCode;
import com.moduta.rental.central.domain.handover.HandoverVerificationRepository;
import com.moduta.rental.central.domain.history.RideHistory;
import com.moduta.rental.central.domain.history.RideHistoryQueryRepository;
import com.moduta.rental.central.domain.history.RideVisibility;
import java.time.ZoneId;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-11 이용 내역 조회(3단계, 조회 전환 후). 철거한 지역의 상세를 보존본으로 답한다. */
@Service
@RequiredArgsConstructor
public class GetMyRide {

    private static final ZoneId KOREA = ZoneId.of("Asia/Seoul");

    private final RideHistoryQueryRepository rides;
    private final HandoverVerificationRepository verifications;
    private final DatabaseTime databaseTime;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public GetMyRideResult execute(TenantId tenantId, String rideId, String userId) {
        // 전환 전에는 없는 번호에도 '전환 전'으로 답한다(D-RNT-163)
        if (!verifications.isSwitched(tenantId.value())) {
            throw new BusinessException(RentalErrorCode.RNT_DETAIL_NOT_SWITCHED);
        }
        RideVisibility visibility = RideVisibility.at(databaseTime.now().atZone(KOREA));
        RideHistory ride = rides.findMinePreserved(tenantId.value(), rideId, userId)
                .filter(found -> visibility.hasDetail(found.getEndedAt()))
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_RIDE_NOT_FOUND));
        return new GetMyRideResult(ride, rides.findReports(rideId));
    }
}
