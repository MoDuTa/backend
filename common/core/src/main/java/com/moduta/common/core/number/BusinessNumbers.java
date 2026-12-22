package com.moduta.common.core.number;

import com.moduta.common.core.deployment.TenantId;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.UUID;

/**
 * 업무 번호와 이벤트 번호를 만든다. UUIDv7(RFC 9562)이고, 한 pod 안에서는 나중에 만든 번호가 늘 더 크다.
 *
 * <p>같은 1밀리초 안에서는 {@code rand_a} 12비트를 순번으로 쓴다. 순번이 넘치거나 시계가 뒤로 가면 마지막 시각에서 이어 간다.
 */
public final class BusinessNumbers {

    private static final int MAX_SEQUENCE = 0xFFF;

    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    private long lastMillis = -1;
    private int sequence;

    public BusinessNumbers(Clock clock) {
        this.clock = clock;
    }

    public synchronized UUID nextUuid() {
        long now = clock.millis();
        if (now > lastMillis) {
            restart(now);
        } else if (sequence < MAX_SEQUENCE) {
            sequence++;
        } else {
            restart(lastMillis + 1);
        }
        long high = (lastMillis << 16) | 0x7000L | sequence;
        long low = (random.nextLong() & 0x3FFFFFFFFFFFFFFFL) | 0x8000000000000000L;
        return new UUID(high, low);
    }

    /** 소문자 36자 번호 */
    public String next() {
        return nextUuid().toString();
    }

    /** 지자체 번호를 앞에 붙인 40자 번호. 대여 번호, 대여소 번호처럼 번호만 보고 지역을 알아야 하는 곳에 쓴다. */
    public String next(TenantId tenantId) {
        return tenantId + "-" + next();
    }

    private void restart(long millis) {
        lastMillis = millis;
        // 순번이 쉽게 넘치지 않게 아래쪽 절반에서 시작한다
        sequence = random.nextInt(0x800);
    }
}
