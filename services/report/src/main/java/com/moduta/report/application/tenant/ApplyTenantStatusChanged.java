package com.moduta.report.application.tenant;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.report.application.tenant.dto.ApplyTenantStatusChangedCommand;
import com.moduta.report.application.tenant.dto.ApplyTenantStatusChangedCommand.ChangeType;
import com.moduta.report.domain.copy.TenantSnapshotRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** F-RPT-08 지자체 운영 종료 반영(EV-TNT-02 수신 반영). 사본 행이 없어 초기 대조가 필요하면 true를 반환한다. */
@Component
@RequiredArgsConstructor
public class ApplyTenantStatusChanged {

    private final TenantSnapshotRepository tenantSnapshotRepository;
    private final DatabaseTime databaseTime;

    @Transactional
    public boolean execute(ApplyTenantStatusChangedCommand command) {
        Instant appliedAt = command.getAppliedAt().truncatedTo(ChronoUnit.MICROS);
        Instant scheduledAt = command.getScheduledAt() == null
                ? null
                : command.getScheduledAt().truncatedTo(ChronoUnit.MICROS);

        if (command.getChangeType() == ChangeType.APPLY) {
            Instant reflectedAt = databaseTime.now().truncatedTo(ChronoUnit.MICROS);
            int inserted = tenantSnapshotRepository.insertIfAbsent(
                    command.getOperationStatus(),
                    command.getAppliedNo(),
                    appliedAt,
                    reflectedAt,
                    command.getChangeNo(),
                    command.getReservationNo(),
                    command.getScheduledStatus(),
                    scheduledAt);
            if (inserted == 0) {
                tenantSnapshotRepository.updateCurrentStatusIfNewer(
                        command.getOperationStatus(), command.getAppliedNo(), appliedAt, reflectedAt);
                tenantSnapshotRepository.updateScheduleIfNewer(
                        command.getChangeNo(), command.getReservationNo(), command.getScheduledStatus(), scheduledAt);
            }
            return false;
        }

        // 예정 등록·교체·취소: 사본 행이 아직 없으면 현재 상태를 채우기 위해 API-TNT-29 대조가 필요하다.
        if (tenantSnapshotRepository.findSingleton().isEmpty()) {
            return true;
        }
        tenantSnapshotRepository.updateScheduleIfNewer(
                command.getChangeNo(), command.getReservationNo(), command.getScheduledStatus(), scheduledAt);
        return false;
    }
}
