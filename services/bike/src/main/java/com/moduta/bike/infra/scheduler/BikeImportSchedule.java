package com.moduta.bike.infra.scheduler;

import com.moduta.bike.application.ProcessBikeImports;
import com.moduta.bike.application.ReconcileTenantStatus;
import com.moduta.bike.domain.copy.TenantBikeRepository;
import com.moduta.common.tenant.TenantStatus;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** F-BIK-07·10 재기동 후 각 인스턴스가 관할 원본을 확인한 뒤에만 대기 행을 맡는다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class BikeImportSchedule {
    private final ProcessBikeImports imports;
    private final ReconcileTenantStatus reconcile;
    private final TenantBikeRepository states;
    private boolean restored;

    @Scheduled(fixedDelayString = "${bike.import.delay:PT2S}")
    @SchedulerLock(name = "F-BIK-07", lockAtMostFor = "5m", lockAtLeastFor = "0s")
    public void execute() {
        if (restore()) imports.execute();
    }

    // 일일 대조는 한 Pod만 수행하므로 이 인스턴스의 첫 회차에서는 별도로 확인한다.
    private synchronized boolean restore() {
        if (restored) return true;
        try {
            reconcile.execute(true);
            restored = states.blocked()
                    || states.state()
                            .filter(state -> {
                                var current = state.copy().current();
                                return !state.recheck() && current != null && current.status() != TenantStatus.ENDED;
                            })
                            .isPresent();
        } catch (RuntimeException ex) {
            log.warn("지자체 종료 상태 복원 실패로 일괄 등록 보류 error={}", ex.getClass().getSimpleName());
        }
        return restored;
    }
}
