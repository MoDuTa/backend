package com.moduta.rental.regional.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 철거 전 운영 작업(F-RNT-34)의 설정
 *
 * @param resendInterval 중앙 rental이 답하지 않거나 5xx로 답했을 때 같은 요청을 다시 보내기까지의 간격(안)(D-RNT-209)
 */
@ConfigurationProperties("moduta.rental.handover")
public record HandoverProperties(@DefaultValue("30s") Duration resendInterval) {}
