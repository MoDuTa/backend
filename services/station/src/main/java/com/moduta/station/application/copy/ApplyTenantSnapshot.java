package com.moduta.station.application.copy;

import static com.moduta.station.domain.StationErrorCode.STN_TENANT_UNAVAILABLE;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.core.error.BusinessException;
import com.moduta.station.domain.copy.TenantSnapshot;
import com.moduta.station.domain.copy.TenantSnapshot.Change;
import com.moduta.station.domain.copy.TenantSnapshot.Decision;
import com.moduta.station.domain.copy.TenantSnapshot.Reservation;
import com.moduta.station.domain.copy.TenantSnapshotRepository;
import com.moduta.station.domain.copy.TenantSnapshotRepository.LockedStatus;
import java.util.Objects;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/** F-STN-12 지자체 상태·정보 변경 반영. 변경이 확정되면 대조 요청에 앞서 등록을 차단한다. */
@Slf4j
@Service
@RequiredArgsConstructor
public class ApplyTenantSnapshot {
    private final TenantSnapshotRepository snapshots;
    private final DeploymentNames names;
    private final TransactionTemplate transaction;
    private volatile boolean startupVerified;

    public record Result(Change change, boolean needsReconciliation) {}

    /** 이전 실행에서 남은 사본만으로는 이 인스턴스의 시작 대조를 대신할 수 없다. */
    public boolean hasReconciledStatus() {
        return startupVerified && snapshots.hasVerifiedStatus();
    }

    public boolean hasReconciledStatus(LockedStatus locked) {
        return startupVerified && !locked.needsReconciliation();
    }

    /** 잘못된 상태 통지 뒤 원본 조회가 실패하면 다음 일반 변경에서도 대조를 다시 시도한다. */
    public void requireReconciliation() {
        snapshots.requireReconciliation();
    }

    /** 원본 요청이 진행되는 동안 새로 발생한 보류는 이전 응답으로 풀지 않는다. */
    public Result execute(Supplier<JsonNode> source) {
        long version = snapshots.reconciliationVersion();
        JsonNode data = source.get();
        return Objects.requireNonNull(transaction.execute(tx -> apply(data, true, version)));
    }

    /** EV-TNT-02의 적용 결과와 재확인 필요 여부를 함께 커밋한다. */
    @Transactional
    public Result execute(JsonNode event) {
        return apply(event, false, 0);
    }

    private Result apply(JsonNode data, boolean fromSource, long version) {
        if (!names.tenantId().orElseThrow().value().equals(data.path("tenantId").asString(""))) {
            throw new BusinessException(STN_TENANT_UNAVAILABLE);
        }
        Change change = TenantStatusMapper.status(data, fromSource);
        LockedStatus locked = snapshots.lockStatus();
        if (fromSource && locked.reconciliationVersion() != version) {
            return new Result(change, true);
        }
        TenantSnapshot previous = locked.snapshot();
        Decision decision = previous.apply(change);
        if (decision.hasChanged()) {
            Reservation scheduled = previous.reservation();
            if (change.closedReservationNo() != null
                    && (scheduled == null || !change.closedReservationNo().equals(scheduled.reservationNo()))) {
                log.warn("지자체의 닫힌 예약 번호가 사본과 다릅니다. 변경 번호 {}", change.changeNo());
            }
            snapshots.saveStatus(decision.snapshot());
        }
        if (decision.needsReconciliation()) {
            snapshots.requireReconciliation();
        } else if (fromSource && decision.snapshot().matchesSource(change)) {
            if (locked.needsReconciliation()) snapshots.completeReconciliation(version);
            if (!startupVerified) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        startupVerified = true;
                    }
                });
            }
        }
        return new Result(change, decision.needsReconciliation());
    }
}
