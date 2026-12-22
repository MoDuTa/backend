package com.moduta.station.application.copy;

import static com.moduta.station.domain.StationErrorCode.STN_TENANT_UNAVAILABLE;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.domain.copy.TenantSnapshot;
import com.moduta.station.domain.copy.TenantSnapshot.Change;
import com.moduta.station.domain.copy.TenantSnapshot.Decision;
import com.moduta.station.domain.copy.TenantSnapshot.Reservation;
import com.moduta.station.domain.copy.TenantSnapshotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** F-STN-12 지자체 상태·정보 변경 반영. 변경이 확정되면 대조 요청에 앞서 등록을 차단한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplyTenantSnapshot {
    private final TenantSnapshotRepository snapshots;
    private final DeploymentNames names;

    /** API-TNT-29 원본 또는 EV-TNT-02를 반영하고 누락이 의심되면 커밋 뒤 원본을 확인하도록 알린다. */
    @Transactional
    public boolean execute(JsonNode data, boolean fromSource) {
        if (!names.tenantId().orElseThrow().value().equals(data.path("tenantId").asString(""))) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        Change change = TenantStatusMapper.status(data, fromSource);
        TenantSnapshot previous = snapshots.lockStatus();
        Decision decision = previous.apply(change);
        if (decision.hasChanged()) {
            Reservation scheduled = previous.reservation();
            if (change.closedReservationNo() != null
                    && (scheduled == null || !change.closedReservationNo().equals(scheduled.reservationNo()))) {
                log.warn("지자체의 닫힌 예약 번호가 사본과 다릅니다. 변경 번호 {}", change.changeNo());
            }
            snapshots.saveStatus(decision.snapshot());
        }
        return decision.needsReconciliation();
    }
}
