package com.moduta.prediction.application.copy;

import com.moduta.prediction.application.port.TenantPort;
import com.moduta.prediction.domain.copy.TenantSnapshotRepository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * F-PRD-04 예측 대상 사본 반영(2단계). 지자체 사본이 없는데 대여소 변경을 받았으면 tenant에 바로 한 번 묻는다(D-PRD-13).
 *
 * <p>대여소 변경을 반영한 트랜잭션이 끝난 뒤에 부른다. 대량 토픽의 변경이 이어질 때 건마다 응답을 기다리지 않도록, 응답을 받지 못하면 {@link #ASK_INTERVAL}
 * 동안 다시 묻지 않는다. 이 시각은 이 pod의 메모리에만 둔다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RestoreTenantCopy {

    private static final Duration ASK_INTERVAL = Duration.ofMinutes(10);

    private final TenantSnapshotRepository snapshots;
    private final TenantPort tenantPort;
    private final ApplyTenantStatus applyTenantStatus;
    private final Clock clock;

    private final AtomicReference<@Nullable Instant> askedAt = new AtomicReference<>();

    /** tenant가 응답하지 않아도 던지지 않는다. 하루 한 번 대조가 채운다. */
    public void execute() {
        if (snapshots.exists() || !claimAsk()) {
            return;
        }
        try {
            applyTenantStatus.execute(tenantPort.getStatus());
            askedAt.set(null);
        } catch (RuntimeException e) {
            log.warn("지자체 사본이 없어 tenant에 물었지만 받지 못했습니다. {}분 뒤나 다음 대조에서 다시 묻습니다", ASK_INTERVAL.toMinutes(), e);
        }
    }

    private boolean claimAsk() {
        Instant now = clock.instant();
        @Nullable Instant last = askedAt.get();
        boolean isWaiting = last != null && now.isBefore(last.plus(ASK_INTERVAL));
        return !isWaiting && askedAt.compareAndSet(last, now);
    }
}
