package com.moduta.payment.domain.check;

import java.time.Duration;
import java.time.OffsetDateTime;

/** 결과를 모르는 승인과 취소를 다시 확인하는 간격과 운영 경보 기준(기능명세서 0.5, D-PAY-13). */
public final class CheckInterval {

    /** 승인이나 취소를 요청한 뒤 거래 없음을 믿을 수 있을 때까지의 시간. 첫 확인도 이만큼 뒤에 한다. */
    public static final Duration SETTLED = Duration.ofMinutes(1);

    private static final int ALERT_THRESHOLD = 10;
    private static final Duration AFTER_THRESHOLD = Duration.ofMinutes(10);
    private static final Duration LONG = Duration.ofHours(1);
    private static final Duration ALERT_AFTER = Duration.ofMinutes(20);

    private CheckInterval() {}

    /**
     * 다음 확인 시각. 아직 알리지 않았으면 결과를 모른 지 20분이 되는 때를 넘기지 않는다. 경보는 확인할 때 보내므로, 20분 직전에 간격이 10분으로
     * 늘면 경보가 30분까지 늦어진다.
     *
     * @param checkCount 방금 한 확인까지 센 횟수
     * @param unresolvedSince 결과를 모르기 시작한 시각
     */
    public static OffsetDateTime nextCheckAt(int checkCount, OffsetDateTime unresolvedSince, OffsetDateTime checkedAt) {
        OffsetDateTime next = checkedAt.plus(after(checkCount));
        OffsetDateTime alertAt = unresolvedSince.plus(ALERT_AFTER);
        return !needsAlert(checkCount, unresolvedSince, checkedAt) && next.isAfter(alertAt) ? alertAt : next;
    }

    /** 다음 확인까지의 시간. 10회까지는 1분, 그 뒤 한 번은 10분, 그다음부터 1시간이다. */
    static Duration after(int checkCount) {
        if (checkCount < ALERT_THRESHOLD) {
            return SETTLED;
        }
        return checkCount == ALERT_THRESHOLD ? AFTER_THRESHOLD : LONG;
    }

    /**
     * ROOT에 알릴 때가 됐는지(F-PAY-07 E1). 확인이 10회를 넘거나 결과를 모른 채 20분이 지난 때부터다. 결제 시뮬레이터가 답하지 않으면 한 회차에 몇
     * 건만 확인해 건마다 횟수가 천천히 늘기 때문에 시간도 함께 본다.
     *
     * @param unresolvedSince 결과를 모르기 시작한 시각
     */
    public static boolean needsAlert(int checkCount, OffsetDateTime unresolvedSince, OffsetDateTime checkedAt) {
        return checkCount > ALERT_THRESHOLD || !checkedAt.isBefore(unresolvedSince.plus(ALERT_AFTER));
    }
}
