package com.moduta.rental.regional.application.bike;

import com.moduta.common.core.error.BusinessException;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.bike.dto.RestoreFoundBikeCommand;
import com.moduta.rental.regional.application.bike.dto.RestoreFoundBikeResult;
import com.moduta.rental.regional.domain.RentalErrorCode;
import com.moduta.rental.regional.domain.bike.AdminNote;
import com.moduta.rental.regional.domain.bike.UsageCause;
import com.moduta.rental.regional.domain.bike.UsageStatus;
import com.moduta.rental.regional.domain.copy.StationCopyRepository;
import com.moduta.rental.regional.domain.copy.TenantSnapshotRepository;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-09 발견 처리(관리자). 자동 발견과 신호 복구는 단말 상태 보고(F-RNT-16)가 한다. */
@Service
@RequiredArgsConstructor
public class RestoreFoundBike {

    private final TenantSnapshotRepository tenants;
    private final BikeLocks bikes;
    private final StationCopyRepository stations;
    private final FoundBikes foundBikes;
    private final DatabaseTime databaseTime;

    /**
     * 미회수 자전거를 발견 대여소의 대기로 되돌린다. bike의 점검 반영은 기다리지 않는다.
     *
     * @throws BusinessException 운영 종료한 지자체이거나, 자전거나 대여소가 사본에 없거나, 그사이 미회수가 아니게 됐을 때(E1)
     */
    @Transactional
    public RestoreFoundBikeResult execute(RestoreFoundBikeCommand command) {
        LockedBike bike = bikes.lock(command.getBikeNo())
                .orElseThrow(() -> new BusinessException(RentalErrorCode.RNT_BIKE_NOT_FOUND));
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        if (tenants.find().filter(snapshot -> snapshot.isEnded(now)).isPresent()) {
            throw new BusinessException(RentalErrorCode.RNT_TENANT_ENDED);
        }
        if (bike.usage().status() != UsageStatus.UNRECOVERED) {
            throw new BusinessException(RentalErrorCode.RNT_BIKE_NOT_UNRECOVERED);
        }
        String stationId = command.getStationId();
        if (stations.findStatus(stationId).isEmpty()) {
            throw new BusinessException(RentalErrorCode.RNT_STATION_NOT_FOUND);
        }
        foundBikes.restore(
                bike, stationId, UsageCause.FOUND, null, new AdminNote(command.getAdminId(), command.getMemo()), now);
        return new RestoreFoundBikeResult(command.getBikeNo(), UsageStatus.IDLE, stationId, false);
    }
}
