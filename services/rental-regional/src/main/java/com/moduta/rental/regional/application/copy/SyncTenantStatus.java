package com.moduta.rental.regional.application.copy;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.rental.regional.application.copy.dto.SyncTenantStatusCommand;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.domain.copy.CopyReconcileLogRepository;
import com.moduta.rental.regional.domain.copy.CopyTarget;
import com.moduta.rental.regional.domain.copy.ReconcileSchedule;
import com.moduta.rental.regional.domain.copy.ReconcileSlot;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * F-RNT-26 사본 갱신·대조(4단계). 종료 적용 확정을 아직 받지 못한 채 정리 확인을 받았으면 지자체 상태를 바로 tenant와 맞춘다.
 *
 * <p>정리 확인에 답한 뒤에 따로 부른다. tenant는 하루에 한 번 물으므로 다시 묻는 간격을 두지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SyncTenantStatus {

    private final TenantPort tenantPort;
    private final ApplyTenantStatus applyTenantStatus;
    private final CopyReconcileLogRepository logs;
    private final ReconcileSchedule schedule;
    private final DatabaseTime databaseTime;

    /** tenant가 응답하지 않으면 지금 사본을 그대로 두고, 그날의 대조를 하나 더 열어 {@link ReconcileCopies}가 이어서 하게 한다(E2·E4). */
    public void execute(SyncTenantStatusCommand command) {
        try {
            boolean isChanged = applyTenantStatus.execute(tenantPort.getStatus(null));
            OffsetDateTime now = now();
            logs.finishIfOpen(latestSlot(now), isChanged ? 1 : 0, now);
        } catch (RuntimeException e) {
            log.warn("정리 확인에 쓸 지자체 상태를 tenant에서 받지 못했습니다: 종료 확정 번호 {}", command.endAppliedNo(), e);
            OffsetDateTime now = now();
            logs.openNextIfFinished(latestSlot(now), now);
        }
    }

    private ReconcileSlot latestSlot(OffsetDateTime now) {
        return logs.findLatest(schedule.current(CopyTarget.TENANT, now));
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
