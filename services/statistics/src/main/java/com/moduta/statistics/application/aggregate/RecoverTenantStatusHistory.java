package com.moduta.statistics.application.aggregate;

import com.moduta.common.tenant.TenantStatus;
import com.moduta.statistics.application.port.TenantHistoryPort;
import com.moduta.statistics.application.port.TenantHistoryPort.TenantHistoryItem;
import com.moduta.statistics.application.port.TenantHistoryPort.TenantHistoryPage;
import com.moduta.statistics.domain.copy.TenantCopyRepository;
import com.moduta.statistics.domain.copy.TenantCopyRepository.TenantSnapshotRow;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-STT-03 통계 사전 집계 반영 (3단계 누락 적용 이력 복구 · Tenant API-TNT-31).
 *
 * <p>트랜잭션 밖에서 API-TNT-31을 조회해 누락 구간을 채우고, 트랜잭션 안에서 연속으로 이어진 지점까지만
 * {@code history_confirmed_no}와 {@code tenant_active_period}를 전진시킨다. 과거 이력 보충으로 현재 상태는 되돌리지 않는다.
 */
@Service
@RequiredArgsConstructor
public class RecoverTenantStatusHistory {

    private static final Logger log = LoggerFactory.getLogger(RecoverTenantStatusHistory.class);
    private static final String HISTORY_SOURCE_LOOKUP = "LOOKUP";

    private final TenantCopyRepository tenantCopyRepository;
    private final TenantHistoryChainAdvancer chainAdvancer;
    private final TenantHistoryPort tenantHistoryPort;
    private final TransactionTemplate transactionTemplate;

    public void execute(String tenantId) {
        Optional<TenantSnapshotRow> initial = tenantCopyRepository.findSnapshot(tenantId);
        if (initial.isEmpty()) {
            return;
        }
        TenantSnapshotRow snap = initial.get();
        if (snap.appliedNo() == null || snap.historyConfirmedNo() >= snap.appliedNo()) {
            return;
        }

        Optional<TenantHistoryPage> pageOpt =
                tenantHistoryPort.fetchStatusHistories(tenantId, snap.historyConfirmedNo());
        if (pageOpt.isEmpty()) {
            log.warn(
                    "F-STT-03 API-TNT-31 조회 실패로 확인 번호를 유지합니다: tenantId={}, historyConfirmedNo={}",
                    tenantId,
                    snap.historyConfirmedNo());
            return;
        }

        TenantHistoryPage page = pageOpt.get();
        Long bound = page.complete() ? null : page.incompleteAfterAppliedNo();
        if (!page.complete() && (bound == null || bound < 0L)) {
            log.warn(
                    "F-STT-03 API-TNT-31 불완전 응답에 기준 번호가 없어 확인 번호를 유지합니다: tenantId={}, historyConfirmedNo={}",
                    tenantId,
                    snap.historyConfirmedNo());
            return;
        }

        transactionTemplate.executeWithoutResult(status -> {
            TenantSnapshotRow locked = tenantCopyRepository.lockSnapshot(tenantId);
            for (TenantHistoryItem item : page.items()) {
                if (!isValidHistoryItem(item)) {
                    continue;
                }
                // 불완전 응답에서 확인 경계(incompleteAfterAppliedNo) 이후 항목은 저장하지 않아 후속 이벤트가 미검증 구간을 확정하지 못하게 한다.
                if (bound != null && item.appliedNo() > bound) {
                    continue;
                }
                tenantCopyRepository.insertStatusHistoryIfAbsent(
                        tenantId,
                        item.appliedNo(),
                        item.previousAppliedNo(),
                        item.operationStatus(),
                        item.appliedAt(),
                        HISTORY_SOURCE_LOOKUP);
            }
            chainAdvancer.advance(locked, bound);
        });
    }

    private static boolean isValidHistoryItem(TenantHistoryItem item) {
        if (item.appliedNo() < 1) {
            return false;
        }
        boolean isRegistered = item.operationStatus() == TenantStatus.REGISTERED;
        if (isRegistered) {
            return item.previousAppliedNo() == null;
        }
        return item.previousAppliedNo() != null && item.previousAppliedNo() < item.appliedNo();
    }
}
