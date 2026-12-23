package com.moduta.common.event;

import java.time.Duration;
import java.util.List;

/**
 * 보내기와 받기가 함께 쓰는 재시도 간격(공통 API·DB 규격 4.3의 6번). 간격을 다 쓰면 마지막 간격을 되풀이하고, 모두 합해 10번까지 한다.
 *
 * @param delays 차례로 기다릴 시간
 */
public record RetrySchedule(List<Duration> delays) {

    public static final int MAX_RETRIES = 10;

    public RetrySchedule {
        if (delays.isEmpty() || delays.size() > MAX_RETRIES) {
            throw new IllegalArgumentException("재시도 간격은 1~%d개여야 합니다: %s".formatted(MAX_RETRIES, delays));
        }
    }

    /**
     * 이번 재시도까지 기다릴 시간.
     *
     * @param retry 몇 번째 재시도인지. 1부터 센다
     */
    public Duration delay(int retry) {
        return delays.get(Math.min(retry, delays.size()) - 1);
    }
}
