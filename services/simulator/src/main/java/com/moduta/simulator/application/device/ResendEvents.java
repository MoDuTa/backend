package com.moduta.simulator.application.device;

import com.moduta.common.core.deployment.ModutaProperties;
import com.moduta.common.persistence.DatabaseTime;
import com.moduta.simulator.domain.device.VirtualDeviceRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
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
 * S1 사건 기록 보내기(E2). 확인받지 못한 사건이 남은 가상 단말을 모두 찾아 다시 보낸다.
 *
 * <p>단말을 집으면서 다음 시각으로 밀기 때문에 두 pod가 함께 돌아도 같은 단말을 나눠 집는다. 한 대가 실패해도 나머지는 계속 보낸다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ResendEvents {

    private static final int BATCH = 50;
    /** 다음 주기와 겹치지 않게 새 묶음은 이때까지만 집는다. 마지막 묶음이 늦어져 겹쳐도 단말은 집은 쪽만 보낸다. */
    private static final Duration CLAIM_FOR = Duration.ofSeconds(45);
    /** DB와 pod의 시계 차이로 받아 주는 폭 */
    private static final Duration CLOCK_GAP = Duration.ofSeconds(5);

    private final VirtualDeviceRepository devices;
    private final SendEvents sendEvents;
    private final ModutaProperties deployment;
    private final DatabaseTime databaseTime;
    private final Clock clock;
    private final TransactionTemplate transaction;

    /**
     * 보낼 때가 된 단말에 모두 다시 보낸다.
     *
     * @return 다시 보낸 단말 수
     */
    public int execute() {
        Instant stopAt = clock.instant().plus(CLAIM_FOR);
        OffsetDateTime now = databaseTime.now().atOffset(ZoneOffset.UTC);
        // 다음 정각보다 조금 앞으로 정한다. DB와 pod의 시계가 조금 달라도 다음 주기를 건너뛰지 않는다
        OffsetDateTime nextSendAt = now.plus(CLOCK_GAP)
                .truncatedTo(ChronoUnit.MINUTES)
                .plusMinutes(1)
                .minus(CLOCK_GAP);
        Map<String, Integer> failures = new ConcurrentSkipListMap<>();
        int resent = 0;
        while (clock.instant().isBefore(stopAt)) {
            List<String> due = Objects.requireNonNull(transaction.execute(
                    status -> devices.claimDueForSend(deployment.tenants(), now, nextSendAt, BATCH)));
            if (due.isEmpty()) {
                break;
            }
            sendAll(due, failures);
            resent += due.size();
        }
        if (!failures.isEmpty()) {
            log.warn("가상 단말 {}대의 사건을 다시 보냈지만 확인받지 못한 단말이 있습니다. 지자체와 까닭별 대수: {}", resent, failures);
        }
        return resent;
    }

    /** 모두 끝날 때까지 기다린다. */
    private void sendAll(List<String> deviceIds, Map<String, Integer> failures) {
        try (ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String deviceId : deviceIds) {
                senders.execute(() -> {
                    String failure = send(deviceId);
                    if (failure != null) {
                        failures.merge(failure, 1, Integer::sum);
                    }
                });
            }
        }
    }

    private @Nullable String send(String deviceId) {
        try {
            return sendEvents.execute(deviceId);
        } catch (RuntimeException e) {
            log.error("가상 단말의 사건을 보내지 못했습니다. deviceId={}", deviceId, e);
            return e.getClass().getSimpleName();
        }
    }
}
