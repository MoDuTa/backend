package com.moduta.rental.regional.application.closing;

import com.moduta.common.core.deployment.DeploymentNames;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.AppliedTenantStatus;
import com.moduta.rental.regional.application.closing.dto.CountRemainingRentalsResult;
import com.moduta.rental.regional.application.copy.dto.SyncTenantStatusCommand;
import com.moduta.rental.regional.domain.copy.TenantSnapshotRepository;
import com.moduta.rental.regional.domain.rental.RemainingRentalRepository;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** F-RNT-29 정리 전 남은 대여 수 조회 */
@Service
@RequiredArgsConstructor
public class CountRemainingRentals {

    /** 도난 전환 뒤 반납 확인 실패를 신고할 수 있는 기간(F-RNT-06) */
    private static final Duration REPORT_PERIOD = Duration.ofDays(7);

    private final TenantSnapshotRepository snapshots;
    private final RemainingRentalRepository remainingRentals;
    private final DeploymentNames names;
    private final DatabaseTime databaseTime;
    private final ApplicationEventPublisher afterCommit;

    /**
     * 종료를 반영한 뒤에만 센다.
     *
     * @param endAppliedNo 운영 종료를 적용 확정한 상태 변경 번호
     */
    @Transactional(readOnly = true)
    public CountRemainingRentalsResult execute(long endAppliedNo) {
        String tenantId = names.tenantId().orElseThrow().value();
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        @Nullable
        AppliedTenantStatus<Boolean> current =
                snapshots.find().map(snapshot -> snapshot.copy().current()).orElse(null);
        @Nullable Long appliedNo = current == null ? null : current.appliedNo();
        if (appliedNo == null || appliedNo < endAppliedNo) {
            // 종료를 모르는 채로 센 0은 정리가 끝난 것이 아니다. 세지 않고, 답한 뒤에 사본을 맞춘다
            afterCommit.publishEvent(new SyncTenantStatusCommand(endAppliedNo));
            return new CountRemainingRentalsResult(tenantId, appliedNo, false, null, now);
        }
        int count = remainingRentals.count(now.minus(REPORT_PERIOD));
        return new CountRemainingRentalsResult(tenantId, appliedNo, true, count, now);
    }
}
