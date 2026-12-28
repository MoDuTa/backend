package com.moduta.mileage.application.target;

import com.moduta.mileage.application.port.TenantPort;
import com.moduta.mileage.application.port.TenantPort.TenantHistoryItem;
import com.moduta.mileage.application.port.TenantPort.TenantHistoryPage;
import com.moduta.mileage.application.port.WaitingEarnProcessorPort;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.HistoryVerification;
import com.moduta.mileage.domain.copy.TenantSnapshotRepository.TenantSnapshotRow;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-MIL-05 실제 상태 변경 이력(API-TNT-31) 복구.
 *
 * <p>트랜잭션 밖에서 tenant API를 페이지 단위로 호출해 빠진 적용 이력을 채우고,
 * 각 페이지 저장 트랜잭션에서 연속 확인 번호(verified_applied_no)와 누락 표시(is_history_gap)를 갱신한다.
 * 누락이 해소되었거나 새 이력이 쌓였으면 이력 대기 중인 적립 건(F-MIL-06 E4)을 재개한다.
 */
@Service
@RequiredArgsConstructor
public class RecoverTenantStatusHistory {

    private static final Logger log = LoggerFactory.getLogger(RecoverTenantStatusHistory.class);
    private static final int MAX_PAGES = 100;

    private final TenantPort tenantPort;
    private final TenantSnapshotRepository snapshotRepository;
    private final TransactionTemplate transactionTemplate;
    private final WaitingEarnProcessorPort waitingEarnProcessorPort;

    /**
     * 지자체의 verified_applied_no 이후 실제 상태 변경 이력을 API-TNT-31로 조회해 채우고, 이력 대기 적립을 재개한다.
     *
     * @return 호출 결과 이력 누락이 해소된 상태(historyGap == false)이면 true
     */
    public boolean execute(String tenantId) {
        return execute(tenantId, true);
    }

    /**
     * 지자체의 verified_applied_no 이후 실제 상태 변경 이력을 API-TNT-31로 조회해 채운다.
     *
     * @param resumeWaitingHistory true면 이력 복구 직후 이력 대기 적립을 재개한다. 최초 정책 저장 전 사본 초기화에서는 false로 호출한다.
     * @return 호출 결과 이력 누락이 해소된 상태(historyGap == false)이면 true
     */
    public boolean execute(String tenantId, boolean resumeWaitingHistory) {
        Optional<TenantSnapshotRow> initial = snapshotRepository.findByTenantId(tenantId);
        if (initial.isEmpty()) {
            return false;
        }
        @Nullable Long afterAppliedNo = initial.get().verifiedAppliedNo();
        boolean anySaved = false;
        boolean gapCleared = !initial.get().historyGap();

        for (int pageIndex = 0; pageIndex < MAX_PAGES; pageIndex++) {
            Optional<TenantHistoryPage> pageOpt = tenantPort.fetchStatusHistories(tenantId, afterAppliedNo);
            if (pageOpt.isEmpty()) {
                // 무응답·503 등: 연속 확인 지점을 유지하고 다음 대조에서 다시 시도한다
                return false;
            }
            TenantHistoryPage page = pageOpt.get();
            if (!page.items().isEmpty()) {
                anySaved = true;
            }

            HistoryVerification verification = transactionTemplate.execute(status -> {
                snapshotRepository.lockByTenantId(tenantId);
                for (TenantHistoryItem item : page.items()) {
                    snapshotRepository.insertHistoryIfAbsent(
                            tenantId,
                            item.appliedNo(),
                            item.previousAppliedNo(),
                            item.status(),
                            item.earnAllowed(),
                            item.appliedAt(),
                            "LOOKUP");
                }
                Long incompleteAfter = page.complete() ? null : page.incompleteAfterAppliedNo();
                return snapshotRepository.recomputeHistoryVerification(tenantId, incompleteAfter);
            });
            if (verification != null) {
                gapCleared = !verification.historyGap();
            }

            if (!page.complete()) {
                break;
            }
            Long nextAfter = page.nextAfterAppliedNo();
            if (nextAfter == null || (afterAppliedNo != null && nextAfter <= afterAppliedNo)) {
                break;
            }
            afterAppliedNo = nextAfter;
        }

        if (resumeWaitingHistory && (anySaved || gapCleared)) {
            try {
                waitingEarnProcessorPort.processWaitingHistory(tenantId);
            } catch (RuntimeException e) {
                log.warn("F-MIL-05 이력 복구 후 적립 대기 재개 실패 tenantId={}: {}", tenantId, e.getMessage());
            }
        }
        return gapCleared;
    }
}
