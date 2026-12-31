package com.moduta.prediction.domain.refresh;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

/**
 * 갱신 한 번의 시각 계산(R-PRD-05, 0.5). 시각은 모두 DB 시계이고 UTC로 다룬다.
 *
 * @param period 갱신 주기. 정책과 목표의 유효 구간이기도 하다
 * @param planPeriod 전체 계획 주기. 한국 시각 0시부터 센다
 * @param startLead 예측 기준 시각보다 회차를 얼마나 먼저 시작하는지
 * @param inputLead 예측 기준 시각보다 입력을 모으는 시각이 얼마나 앞서는지
 * @param callDelay 입력을 모으는 시각부터 부를 때까지
 * @param backlogWait 밀린 재고·이용 이벤트를 기다리는 시간
 * @param backlogInterval 기다리는 동안 다시 보는 간격
 * @param backlogAllowance 기다린 뒤에도 남았을 때 봐주는 마지막 시간
 * @param opsValidity 운행 현황의 유효 시간
 * @param stopAfter 갱신 중단 기준
 * @param errorDelay 구간이 끝나고 예측 오차를 남길 때까지
 * @param errorStopMargin 다음 회차를 시작하기 얼마 전에 예측 오차 계산을 멈추는지
 */
public record RefreshTiming(
        Duration period,
        Duration planPeriod,
        Duration startLead,
        Duration inputLead,
        Duration callDelay,
        Duration backlogWait,
        Duration backlogInterval,
        Duration backlogAllowance,
        Duration opsValidity,
        Duration stopAfter,
        Duration errorDelay,
        Duration errorStopMargin) {

    /** 한국 시각의 정각과 짝수 시를 맞춘다. 한국은 서머타임이 없어 차이가 늘 같다. */
    private static final Duration KOREA_OFFSET = Duration.ofHours(9);

    public RefreshTiming {
        requirePositive(period, planPeriod, startLead, inputLead, backlogInterval, opsValidity, stopAfter);
        if (startLead.compareTo(inputLead) <= 0 || startLead.compareTo(period) >= 0) {
            throw new IllegalArgumentException("회차는 입력을 모으는 시각보다 먼저, 앞 회차의 기준 시각보다 늦게 시작해야 합니다");
        }
        if (period.toMinutes() == 0 || planPeriod.toMillis() % period.toMillis() != 0) {
            throw new IllegalArgumentException("전체 계획 주기는 갱신 주기의 배수여야 합니다");
        }
    }

    /**
     * 지금 시작한 실행이 맡을 예측 기준 시각.
     *
     * <p>시작하는 시각이 조금 이르거나 늦어도 같은 회차가 나온다. pod와 DB의 시계가 1분까지 달라도 되고, 늦게 시작했으면 그 회차를 늦게 한다.
     */
    public OffsetDateTime baseAt(OffsetDateTime now) {
        return floor(now.plus(startLead).plus(Duration.ofMinutes(1)), period);
    }

    /** 입력을 모으는 시각. 재고와 이용 건수를 세는 끝(제외) */
    public OffsetDateTime snapshotAt(OffsetDateTime baseAt) {
        return baseAt.minus(inputLead);
    }

    public OffsetDateTime callAt(OffsetDateTime baseAt) {
        return snapshotAt(baseAt).plus(callDelay);
    }

    /** 이 시각 전까지 보낸 이벤트가 남아 있으면 밀린 것이다. */
    public OffsetDateTime backlogLimit(OffsetDateTime baseAt) {
        return snapshotAt(baseAt).minus(backlogAllowance);
    }

    /** 정책과 목표가 끝나는 시각(제외) */
    public OffsetDateTime validUntil(OffsetDateTime baseAt) {
        return baseAt.plus(period);
    }

    public boolean isPlanBoundary(OffsetDateTime baseAt) {
        return floor(baseAt, planPeriod).isEqual(baseAt);
    }

    /** 이 회차에 받은 전체 계획이 끝나는 시각(제외). 정각이 아닌 회차에 받아도 다음 정기 경계까지다. */
    public OffsetDateTime planUntil(OffsetDateTime baseAt) {
        return floor(baseAt, planPeriod).plus(planPeriod);
    }

    /** 현황 시각이나 받은 시각이 유효 시간 밖인지(R-PRD-05). AI 서버가 받는 조건과 같다. */
    public boolean isStaleOps(OffsetDateTime baseAt, OffsetDateTime statusAt, OffsetDateTime receivedAt) {
        OffsetDateTime snapshotAt = snapshotAt(baseAt);
        return !statusAt.isAfter(snapshotAt.minus(opsValidity))
                || statusAt.isAfter(receivedAt)
                || !receivedAt.isBefore(snapshotAt);
    }

    /** 마지막 성공이나 첫 실패가 이 시각이거나 그 전이면 갱신 중단 기준이 지난 것이다. */
    public OffsetDateTime stopLimit(OffsetDateTime baseAt) {
        return baseAt.minus(stopAfter);
    }

    /** 이 시각까지 끝난 구간의 예측 오차를 남긴다. */
    public OffsetDateTime errorDueAt(OffsetDateTime baseAt) {
        return baseAt.minus(errorDelay);
    }

    /** 예측 오차 계산을 멈추는 시각(D-PRD-45) */
    public OffsetDateTime errorStopAt(OffsetDateTime baseAt) {
        return baseAt.plus(period).minus(startLead).minus(errorStopMargin);
    }

    private static OffsetDateTime floor(OffsetDateTime time, Duration unit) {
        long unitMillis = unit.toMillis();
        long korean = time.toInstant().toEpochMilli() + KOREA_OFFSET.toMillis();
        return Instant.ofEpochMilli(korean - Math.floorMod(korean, unitMillis) - KOREA_OFFSET.toMillis())
                .atOffset(ZoneOffset.UTC);
    }

    private static void requirePositive(Duration... durations) {
        for (Duration duration : durations) {
            if (!duration.isPositive()) {
                throw new IllegalArgumentException("갱신의 시간 설정은 0보다 커야 합니다: " + duration);
            }
        }
    }
}
