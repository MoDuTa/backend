package com.moduta.rental.regional.application.copy;

import com.moduta.common.persistence.DatabaseTime;
import com.moduta.common.tenant.TenantReservation;
import com.moduta.rental.regional.application.port.TenantPort;
import com.moduta.rental.regional.domain.copy.TenantSnapshotRepository;
import com.moduta.rental.regional.domain.copy.TenantStatusUpdate;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-RNT-28 지자체 상태 변경 반영(7단계). 적용 시각에서 5분(안)이 지나도록 확정이 오지 않은 예정을 tenant에 한 번 묻는다.
 *
 * <p>답을 받은 뒤에만 물었다고 남긴다. 응답이 없으면 사본을 그대로 두고 다음 주기에 다시 묻는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class CheckDelayedTenantStatus {

    private static final Duration DELAY = Duration.ofMinutes(5);

    private final TenantSnapshotRepository snapshots;
    private final TenantPort tenantPort;
    private final ApplyTenantStatus applyTenantStatus;
    private final TransactionTemplate transaction;
    private final DatabaseTime databaseTime;

    public void execute() {
        snapshots
                .find()
                .flatMap(snapshot -> snapshot.findDelayedReservation(now(), DELAY))
                .ifPresent(this::ask);
    }

    private void ask(TenantReservation<Boolean> reservation) {
        long reservationNo = reservation.reservationNo();
        TenantStatusUpdate status;
        try {
            status = tenantPort.getStatus(reservationNo);
        } catch (RuntimeException e) {
            log.warn("적용 확정이 늦은 예정을 tenant에 확인하지 못했습니다. 다음 주기에 다시 묻습니다: 예약 {}", reservationNo, e);
            return;
        }
        transaction.executeWithoutResult(tx -> {
            applyTenantStatus.execute(status);
            snapshots.markScheduleAskedIfSame(reservationNo, now());
        });
    }

    private OffsetDateTime now() {
        return databaseTime.now().atOffset(ZoneOffset.UTC);
    }
}
