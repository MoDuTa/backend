package com.moduta.simulator.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 결제 시뮬레이터의 시간 값.
 *
 * @param noResponseHold 답하지 않는 요청의 연결을 잡아 두는 시간. payment의 응답 대기(10초)보다 길어야 한다
 * @param lateApprovalDelay 늦은 승인 카드의 승인이 거래 조회에 보이기까지의 시간
 */
@ConfigurationProperties("moduta.simulator.pg")
public record PgProperties(
        @DefaultValue("15s") Duration noResponseHold,
        @DefaultValue("5m") Duration lateApprovalDelay) {}
