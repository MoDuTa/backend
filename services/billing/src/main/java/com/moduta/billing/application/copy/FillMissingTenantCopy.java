package com.moduta.billing.application.copy;

import com.moduta.billing.application.port.TenantPort;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * F-BIL-22 지자체 상태 사본 갱신과 운영 중지·종료 시 이용권 보유자 알림(4단계). 사본에 없는 지자체의 요청을 받았을 때 그 지자체만 tenant에 묻는다.
 *
 * <p>요청한 시민은 기다리지 않는다. 실패해도 시민이 다시 시도하거나 하루 한 번 대조할 때 채워진다(D-BIL-61).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FillMissingTenantCopy {

    /** 같은 지자체를 다시 묻기까지의 간격(기능명세서 0.5) */
    private static final Duration INTERVAL = Duration.ofMinutes(1);

    private final TenantPort tenantPort;
    private final ApplyTenantStatus applyTenantStatus;
    private final Clock clock;

    /** 지자체 번호가 세 자리라 많아야 1,000건이다. pod마다 따로 센다. */
    private final Map<String, Instant> askedAt = new ConcurrentHashMap<>();

    /** 사본에 없는 지자체의 요청을 받았다. */
    public record Requested(String tenantId) {}

    public void execute(String tenantId) {
        if (!claim(tenantId)) {
            return;
        }
        try {
            tenantPort.findStatus(tenantId).ifPresent(applyTenantStatus::execute);
        } catch (RuntimeException e) {
            log.warn("사본에 없는 지자체의 상태를 받지 못했습니다. 다음 요청이나 대조에서 다시 합니다: {}", tenantId, e);
        }
    }

    /** 시각은 등록할 차례가 온 뒤에 읽는다. 먼저 읽어 두면 겹친 요청이 등록한 시각이 더 앞서 보여 둘 다 묻는다. */
    private boolean claim(String tenantId) {
        AtomicBoolean isClaimed = new AtomicBoolean();
        askedAt.compute(tenantId, (id, last) -> {
            Instant now = clock.instant();
            if (isRecent(last, now)) {
                return last;
            }
            isClaimed.set(true);
            return now;
        });
        return isClaimed.get();
    }

    /** 시계가 뒤로 가 마지막 시각이 앞서 있으면 다시 묻는다. */
    private static boolean isRecent(@Nullable Instant last, Instant now) {
        return last != null && !now.isBefore(last) && now.isBefore(last.plus(INTERVAL));
    }
}
