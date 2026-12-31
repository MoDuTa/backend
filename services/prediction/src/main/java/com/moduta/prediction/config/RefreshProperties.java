package com.moduta.prediction.config;

import com.moduta.prediction.domain.refresh.RefreshTiming;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 예측 갱신의 기준값(기능명세서 0.5). AI팀과 정한 "(안)" 값이 섞여 있어 배포 설정으로 바꿀 수 있게 둔다. 항목의 뜻은 {@link RefreshTiming}에 있다.
 *
 * <p>주기나 시작하는 시각을 바꾸면 {@code moduta.prediction.refresh.cron}도 함께 바꾼다.
 */
@ConfigurationProperties("moduta.prediction.refresh")
public record RefreshProperties(
        @DefaultValue("10m") Duration period,
        @DefaultValue("2h") Duration planPeriod,
        @DefaultValue("150s") Duration startLead,
        @DefaultValue("2m") Duration inputLead,
        @DefaultValue("5s") Duration callDelay,
        @DefaultValue("20s") Duration backlogWait,
        @DefaultValue("5s") Duration backlogInterval,
        @DefaultValue("30s") Duration backlogAllowance,
        @DefaultValue("10m") Duration opsValidity,
        @DefaultValue("30m") Duration stopAfter,
        @DefaultValue("10m") Duration errorDelay,
        @DefaultValue("1m") Duration errorStopMargin) {

    RefreshTiming toTiming() {
        return new RefreshTiming(
                period,
                planPeriod,
                startLead,
                inputLead,
                callDelay,
                backlogWait,
                backlogInterval,
                backlogAllowance,
                opsValidity,
                stopAfter,
                errorDelay,
                errorStopMargin);
    }
}
