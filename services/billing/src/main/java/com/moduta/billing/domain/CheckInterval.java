package com.moduta.billing.domain;

import java.time.Duration;

/** 결과를 모르는 결제와 환불을 payment에 다시 확인하는 간격과 운영 경보 기준(기능명세서 0.5, F-BIL-21 4단계). */
public final class CheckInterval {

    private static final int ALERT_THRESHOLD = 10;
    private static final Duration UNTIL_THRESHOLD = Duration.ofMinutes(1);
    private static final Duration AFTER_THRESHOLD = Duration.ofMinutes(10);
    private static final Duration LONG = Duration.ofHours(1);

    private CheckInterval() {}

    /**
     * 다음 확인까지의 시간. 10회까지는 1분, 그 뒤 한 번은 10분, 그다음부터 1시간이다.
     *
     * @param checkCount 이번 확인까지 센 횟수
     */
    public static Duration after(int checkCount) {
        if (checkCount < ALERT_THRESHOLD) {
            return UNTIL_THRESHOLD;
        }
        return checkCount == ALERT_THRESHOLD ? AFTER_THRESHOLD : LONG;
    }

    /** 확인이 10회를 넘어 ROOT에 알릴 때가 됐는지(F-BIL-21 E2) */
    public static boolean isOverdue(int checkCount) {
        return checkCount > ALERT_THRESHOLD;
    }
}
