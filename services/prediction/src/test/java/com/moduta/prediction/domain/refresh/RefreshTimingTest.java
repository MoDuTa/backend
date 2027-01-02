package com.moduta.prediction.domain.refresh;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import com.moduta.prediction.config.RefreshProperties;
import com.moduta.prediction.infra.scheduler.RefreshForecastsScheduler;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.support.CronExpression;

class RefreshTimingTest {

    private static final OffsetDateTime BASE = at("08:30:00");

    /** 설정을 비웠을 때의 값이 명세의 기준값이다. */
    private final RefreshTiming timing = timing(new MockEnvironment());

    private static RefreshTiming timing(MockEnvironment environment) {
        RefreshProperties properties =
                Binder.get(environment).bindOrCreate("moduta.prediction.refresh", RefreshProperties.class);
        return new RefreshTiming(
                properties.period(),
                properties.planPeriod(),
                properties.startLead(),
                properties.inputLead(),
                properties.callDelay(),
                properties.backlogWait(),
                properties.backlogInterval(),
                properties.backlogAllowance(),
                properties.opsValidity(),
                properties.stopAfter(),
                properties.errorDelay(),
                properties.errorStopMargin());
    }

    private static OffsetDateTime at(String time) {
        return OffsetDateTime.parse("2026-12-29T" + time + "+09:00");
    }

    @ParameterizedTest
    @CsvSource({
        "08:26:30, 08:30:00",
        "08:27:30, 08:30:00",
        "08:29:00, 08:30:00",
        "08:36:29, 08:30:00",
        "08:36:30, 08:40:00",
    })
    @DisplayName("F-PRD-05 1단계 시작이 조금 이르거나 늦어도 같은 예측 기준 시각을 맡는다")
    void findsBaseAt(String now, String baseAt) {
        assertThat(timing.baseAt(at(now))).isEqualTo(at(baseAt));
    }

    @Test
    @DisplayName("기능명세서 0.5 한 회차의 시각")
    void calculatesTimes() {
        assertThat(timing.snapshotAt(BASE)).isEqualTo(at("08:28:00"));
        assertThat(timing.callAt(BASE)).isEqualTo(at("08:28:05"));
        assertThat(timing.backlogLimit(BASE)).isEqualTo(at("08:27:30"));
        assertThat(timing.backlogWait()).isEqualTo(Duration.ofSeconds(20));
        assertThat(timing.validUntil(BASE)).isEqualTo(at("08:40:00"));
        assertThat(timing.stopLimit(BASE)).isEqualTo(at("08:00:00"));
        assertThat(timing.errorDueAt(BASE)).isEqualTo(at("08:20:00"));
        assertThat(timing.errorStopAt(BASE)).isEqualTo(at("08:36:30"));
    }

    @ParameterizedTest
    @CsvSource({"00:00:00, true", "08:00:00, true", "09:00:00, false", "08:10:00, false", "22:00:00, true"})
    @DisplayName("R-PRD-05 전체 계획은 한국 시각 짝수 시 정각이다")
    void findsPlanBoundary(String baseAt, boolean isBoundary) {
        assertThat(timing.isPlanBoundary(at(baseAt))).isEqualTo(isBoundary);
    }

    @ParameterizedTest
    @CsvSource({
        "08:18:00, 08:27:31, true",
        "08:18:01, 08:27:31, false",
        "08:27:31, 08:27:31, false",
        "08:27:32, 08:27:31, true",
        "08:27:30, 08:27:59, false",
        "08:27:30, 08:28:00, true",
    })
    @DisplayName("R-PRD-05 현황 시각은 받은 시각보다 늦지 않고 둘 다 입력을 모으는 시각 전, 10분 안이어야 한다")
    void findsStaleOps(String statusAt, String receivedAt, boolean isStale) {
        assertThat(timing.isStaleOps(BASE, at(statusAt), at(receivedAt))).isEqualTo(isStale);
    }

    @Test
    @DisplayName("F-PRD-05 1단계 매시 7분 30초부터 10분마다 시작해 다음 정각의 회차를 맡는다")
    void startsBeforeBaseAt() throws Exception {
        String cron = RefreshForecastsScheduler.class
                .getMethod("run")
                .getAnnotation(Scheduled.class)
                .cron();
        CronExpression expression = CronExpression.parse(new MockEnvironment().resolvePlaceholders(cron));
        var next = expression.next(at("08:20:00").atZoneSameInstant(ZoneId.of("Asia/Seoul")));
        assertThat(next.toOffsetDateTime()).isEqualTo(at("08:27:30"));
        assertThat(expression.next(next).toOffsetDateTime()).isEqualTo(at("08:37:30"));
        assertThat(timing.baseAt(next.toOffsetDateTime())).isEqualTo(BASE);
    }

    @Test
    @DisplayName("설정이 서로 맞지 않으면 뜨지 않는다")
    void rejectsBadSettings() {
        assertThatIllegalArgumentException()
                .isThrownBy(() -> timing(new MockEnvironment()
                        .withProperty("moduta.prediction.refresh.start-lead", "2m")
                        .withProperty("moduta.prediction.refresh.input-lead", "2m")));
        assertThatIllegalArgumentException()
                .isThrownBy(() ->
                        timing(new MockEnvironment().withProperty("moduta.prediction.refresh.plan-period", "25m")));
        assertThatIllegalArgumentException()
                .isThrownBy(() ->
                        timing(new MockEnvironment().withProperty("moduta.prediction.refresh.ops-validity", "0s")));
    }
}
