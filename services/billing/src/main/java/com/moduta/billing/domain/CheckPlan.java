package com.moduta.billing.domain;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;

/**
 * 결과를 모르는 결제나 환불을 payment에 다시 확인할 때 그 뒤를 정한 것(기능명세서 0.5, F-BIL-21 4단계). 이번에도 결과를 모르면 이대로 한다.
 *
 * @param checkCount 이번 확인까지 센 횟수
 * @param nextCheckAt 다음에 확인할 시각
 * @param needsAlert ROOT에 알릴 때가 됐는지(E2)
 */
public record CheckPlan(int checkCount, OffsetDateTime nextCheckAt, boolean needsAlert) {

    private static final int ALERT_THRESHOLD = 10;

    /** payment가 답하지 않으면 한 회차에 몇 건만 확인해 건마다 횟수가 천천히 늘기 때문에 시간도 함께 본다(D-BIL-25) */
    private static final Duration ALERT_AFTER = Duration.ofMinutes(20);

    private static final Duration EVERY_ROUND = Duration.ofMinutes(1);
    private static final Duration AFTER_THRESHOLD = Duration.ofMinutes(10);
    private static final Duration LONG = Duration.ofHours(1);

    /**
     * 10회까지는 1분, 그 뒤 한 번은 10분, 그다음부터 1시간 뒤에 다시 확인한다.
     *
     * <p>경보는 확인할 때 보낸다. 아직 알릴 때가 아니면 다음 확인을 20분이 되는 때보다 늦게 잡지 않아 경보가 늦어지지 않게 한다.
     *
     * @param unresolvedSince 결과를 모르기 시작한 시각
     * @param checkedAt 회차가 시작된 분. 부른 시각에서 세면 매분 도는 다음 회차가 몇 밀리초 차이로 건너뛴다
     */
    public static CheckPlan widening(int checkCount, OffsetDateTime unresolvedSince, OffsetDateTime checkedAt) {
        OffsetDateTime next = checkedAt.plus(intervalAfter(checkCount));
        OffsetDateTime alertAt = alertAt(unresolvedSince);
        boolean needsAlert = needsAlert(checkCount, alertAt, checkedAt);
        return new CheckPlan(checkCount, !needsAlert && next.isAfter(alertAt) ? alertAt : next, needsAlert);
    }

    /** 결제 번호를 받지 못한 결제는 받을 때까지 회차마다 확인한다(D-BIL-24). 값의 뜻은 {@link #widening}과 같다. */
    public static CheckPlan everyRound(int checkCount, OffsetDateTime unresolvedSince, OffsetDateTime checkedAt) {
        return new CheckPlan(
                checkCount, checkedAt.plus(EVERY_ROUND), needsAlert(checkCount, alertAt(unresolvedSince), checkedAt));
    }

    private static Duration intervalAfter(int checkCount) {
        if (checkCount < ALERT_THRESHOLD) {
            return EVERY_ROUND;
        }
        return checkCount == ALERT_THRESHOLD ? AFTER_THRESHOLD : LONG;
    }

    /** 회차가 분마다 돌므로 분 단위로 센다. 초까지 세면 몇 초 모자란 건이 줄 맨 뒤로 가, 밀린 건이 많을 때 한 바퀴를 더 기다린다. */
    private static OffsetDateTime alertAt(OffsetDateTime unresolvedSince) {
        return unresolvedSince.truncatedTo(ChronoUnit.MINUTES).plus(ALERT_AFTER);
    }

    private static boolean needsAlert(int checkCount, OffsetDateTime alertAt, OffsetDateTime checkedAt) {
        return checkCount > ALERT_THRESHOLD || !checkedAt.isBefore(alertAt);
    }
}
