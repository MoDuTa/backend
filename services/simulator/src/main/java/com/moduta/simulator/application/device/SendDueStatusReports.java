package com.moduta.simulator.application.device;

import com.moduta.common.core.deployment.ModutaProperties;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.domain.device.DueReport;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * F-SIM-10 상태 보고 보내기(2단계). 보고할 때가 된 가상 단말을 모두 찾아 보낸다.
 *
 * <p>단말을 집으면서 다음 시각으로 밀기 때문에 두 pod가 함께 돌아도 단말마다 한 번만 보낸다. 한 대가 실패해도 나머지는 계속 보낸다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SendDueStatusReports {

    private static final int BATCH = 100;
    /** 다음 주기와 겹치지 않게 새 묶음은 이때까지만 집는다. 남은 단말은 다음 주기에 먼저 집는다. */
    private static final Duration CLAIM_FOR = Duration.ofSeconds(45);

    private final VirtualDeviceRepository devices;
    private final SendStatusReport sendStatusReport;
    private final ModutaProperties deployment;
    private final DatabaseTime databaseTime;
    private final Clock clock;
    private final TransactionTemplate transaction;

    /**
     * 보고할 때가 된 단말의 상태를 모두 보낸다.
     *
     * @return 이번에 맡은 단말 수
     */
    public int execute() {
        Instant stopAt = clock.instant().plus(CLAIM_FOR);
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        Map<String, Integer> failures = new ConcurrentSkipListMap<>();
        int claimed = 0;
        while (clock.instant().isBefore(stopAt)) {
            List<DueReport> due = Objects.requireNonNull(
                    transaction.execute(status -> devices.claimDueForReport(deployment.tenants(), now, BATCH)));
            if (due.isEmpty()) {
                break;
            }
            sendAll(due, failures);
            claimed += due.size();
        }
        if (!failures.isEmpty()) {
            log.warn("가상 단말 {}대 가운데 상태 보고를 보내지 못한 단말이 있습니다. 지자체와 까닭별 대수: {}", claimed, failures);
        }
        return claimed;
    }

    /** 모두 끝날 때까지 기다린다. */
    private void sendAll(List<DueReport> reports, Map<String, Integer> failures) {
        try (ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor()) {
            for (DueReport due : reports) {
                senders.execute(() -> {
                    String failure = send(due);
                    if (failure != null) {
                        failures.merge(failure, 1, Integer::sum);
                    }
                });
            }
        }
    }

    private @Nullable String send(DueReport due) {
        try {
            return sendStatusReport.execute(due);
        } catch (RuntimeException e) {
            log.error("가상 단말의 상태 보고를 보내지 못했습니다. deviceId={}", due.deviceId(), e);
            return e.getClass().getSimpleName();
        }
    }
}
