package com.moduta.statistics.application.aggregate;

import com.moduta.common.tenant.TenantStatus;
import com.moduta.statistics.domain.copy.TenantCopyRepository;
import com.moduta.statistics.domain.copy.TenantCopyRepository.StatusHistoryRow;
import com.moduta.statistics.domain.copy.TenantCopyRepository.TenantSnapshotRow;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * F-STT-03 3단계 지자체 적용 이력 연속 확인 및 활성 기간(`tenant_active_period`) 갱신 도우미.
 *
 * <p>반드시 {@code tenant_snapshot} 행을 {@code FOR UPDATE}로 잠근 트랜잭션 안에서 호출한다.
 */
@Component
@RequiredArgsConstructor
class TenantHistoryChainAdvancer {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private final TenantCopyRepository tenantCopyRepository;

    long advance(TenantSnapshotRow snapshot, @Nullable Long maxConfirmedBound) {
        Long appliedNo = snapshot.appliedNo();
        long confirmed = snapshot.historyConfirmedNo();
        if (appliedNo == null || confirmed >= appliedNo) {
            return confirmed;
        }

        String tenantId = snapshot.tenantId();
        List<StatusHistoryRow> histories = tenantCopyRepository.findHistoriesAfter(tenantId, confirmed);
        for (StatusHistoryRow row : histories) {
            if (row.appliedNo() > appliedNo) {
                break;
            }
            if (maxConfirmedBound != null && row.appliedNo() > maxConfirmedBound) {
                break;
            }
            if (!isNextInChain(confirmed, row)) {
                break;
            }

            LocalDate changeDate = row.appliedAt().atZone(KST).toLocalDate();
            boolean activate = row.status() == TenantStatus.ACTIVE;
            int updated = tenantCopyRepository.advanceHistoryConfirmedIfMatches(
                    tenantId, confirmed, row.appliedNo(), activate, activate ? changeDate : null);
            if (updated == 0) {
                break;
            }

            if (row.status() == TenantStatus.ACTIVE) {
                tenantCopyRepository.openActivePeriodIfNoneOpen(tenantId, changeDate, row.appliedNo());
            } else if (row.status() == TenantStatus.PAUSED || row.status() == TenantStatus.ENDED) {
                tenantCopyRepository.closeOpenActivePeriod(tenantId, changeDate, row.appliedNo());
            }
            confirmed = row.appliedNo();
        }
        return confirmed;
    }

    private static boolean isNextInChain(long confirmed, StatusHistoryRow row) {
        if (confirmed == 0L) {
            return row.prevAppliedNo() == null && row.status() == TenantStatus.REGISTERED;
        }
        return Long.valueOf(confirmed).equals(row.prevAppliedNo());
    }
}
