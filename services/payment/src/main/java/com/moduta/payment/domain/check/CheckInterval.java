package com.moduta.payment.domain.check;

import java.time.Duration;

/** 결과를 모르는 승인과 취소를 다시 확인하는 간격과 운영 경보 기준(기능명세서 0.5, D-PAY-13). */
public final class CheckInterval {

    /** 승인이나 취소를 요청한 뒤 거래 없음을 믿을 수 있을 때까지의 시간. 첫 확인도 이만큼 뒤에 한다. */
    public static final Duration SETTLED = Duration.ofMinutes(1);

    private static final int ALERT_THRESHOLD = 10;
    private static final Duration AFTER_THRESHOLD = Duration.ofMinutes(10);
    private static final Duration LONG = Duration.ofHours(1);

    private CheckInterval() {}

    /**
     * 다음 확인까지의 시간. 10회까지는 1분, 그 뒤 한 번은 10분, 그다음부터 1시간이다.
     *
     * @param checkCount 방금 한 확인까지 센 횟수
     */
    public static Duration after(int checkCount) {
        if (checkCount < ALERT_THRESHOLD) {
            return SETTLED;
        }
        return checkCount == ALERT_THRESHOLD ? AFTER_THRESHOLD : LONG;
    }

    /** ROOT에 알릴 만큼 확인했는지(F-PAY-07 E1). 10회를 넘은 때부터다. */
    public static boolean isOverThreshold(int checkCount) {
        return checkCount > ALERT_THRESHOLD;
    }
}
