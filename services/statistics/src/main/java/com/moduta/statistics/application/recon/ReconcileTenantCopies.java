package com.moduta.statistics.application.recon;

import com.moduta.statistics.application.aggregate.RecoverTenantStatusHistory;
import com.moduta.statistics.application.port.TenantSyncPort;
import com.moduta.statistics.application.port.TenantSyncPort.TenantInfoItem;
import com.moduta.statistics.application.port.TenantSyncPort.TenantReservation;
import com.moduta.statistics.application.port.TenantSyncPort.TenantStatusSnapshot;
import com.moduta.statistics.domain.copy.TenantCopyRepository;
import com.moduta.statistics.domain.copy.TenantCopyRepository.TenantSnapshotRow;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-STT-04 일 1회 지자체 사본 대조(Tenant API-TNT-30·29·31).
 *
 * <p>트랜잭션 밖에서 API-TNT-30으로 기본 정보 목록을 받아 이름 사본을 맞추고, 각 지자체의 API-TNT-29로
 * 현재 적용 번호·최신 변경 번호·유효 예정 한 건을 복원한 뒤, 이력 확인 번호가 뒤처진 지자체는 API-TNT-31로 누락 이력을 채운다.
 */
@Service
@RequiredArgsConstructor
public class ReconcileTenantCopies {

    private static final Logger log = LoggerFactory.getLogger(ReconcileTenantCopies.class);

    private final TenantSyncPort tenantSyncPort;
    private final TenantCopyRepository tenantCopyRepository;
    private final RecoverTenantStatusHistory recoverTenantStatusHistory;
    private final TransactionTemplate transactionTemplate;

    public int execute() {
        Set<String> targetTenantIds = new LinkedHashSet<>();

        Optional<List<TenantInfoItem>> infoListOpt = tenantSyncPort.fetchTenantInfoList();
        if (infoListOpt.isPresent()) {
            for (TenantInfoItem item : infoListOpt.get()) {
                targetTenantIds.add(item.tenantId());
                try {
                    transactionTemplate.executeWithoutResult(status -> {
                        tenantCopyRepository.ensureSnapshotExists(item.tenantId());
                        tenantCopyRepository.lockSnapshot(item.tenantId());
                        tenantCopyRepository.updateNameIfNewer(item.tenantId(), item.tenantName(), item.infoChangeNo());
                    });
                } catch (RuntimeException e) {
                    log.warn("F-STT-04 지자체 이름 사본 저장 중 예외 발생 tenantId={}: {}", item.tenantId(), e.getMessage());
                }
            }
        } else {
            log.warn("F-STT-04 API-TNT-30 조회 실패로 기존 지자체 사본 목록만 대조합니다");
        }

        targetTenantIds.addAll(tenantCopyRepository.findAllSnapshotTenantIds());

        int synced = 0;
        for (String tenantId : targetTenantIds) {
            try {
                Optional<TenantStatusSnapshot> statusOpt = tenantSyncPort.fetchTenantStatus(tenantId);
                if (statusOpt.isPresent()) {
                    applyTenantStatus(statusOpt.get());
                    synced++;
                }
                recoverTenantStatusHistory.execute(tenantId);
            } catch (RuntimeException e) {
                log.warn("F-STT-04 지자체 사본 대조 중 예외 발생 tenantId={}: {}", tenantId, e.getMessage());
            }
        }
        return synced;
    }

    private void applyTenantStatus(TenantStatusSnapshot remote) {
        TenantReservation reservation = remote.reservation();
        transactionTemplate.executeWithoutResult(status -> {
            tenantCopyRepository.ensureSnapshotExists(remote.tenantId());
            TenantSnapshotRow locked = tenantCopyRepository.lockSnapshot(remote.tenantId());
            if (locked.currentStatus() == null) {
                tenantCopyRepository.initializeStatusIfEmpty(
                        remote.tenantId(),
                        remote.operationStatus(),
                        remote.appliedNo(),
                        remote.appliedAt(),
                        remote.latestChangeNo(),
                        reservation == null ? null : reservation.reservationNo(),
                        reservation == null ? null : reservation.targetStatus(),
                        reservation == null ? null : reservation.effectiveAt());
                return;
            }
            tenantCopyRepository.updateReservationIfNewer(
                    remote.tenantId(),
                    remote.latestChangeNo(),
                    reservation == null ? null : reservation.reservationNo(),
                    reservation == null ? null : reservation.targetStatus(),
                    reservation == null ? null : reservation.effectiveAt());
            tenantCopyRepository.updateAppliedStatusIfNewer(
                    remote.tenantId(), remote.operationStatus(), remote.appliedNo(), remote.appliedAt());
        });
    }
}
