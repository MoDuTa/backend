package com.moduta.rental.regional.config;

import java.time.LocalTime;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.format.annotation.DateTimeFormat;

/**
 * 사본 대조의 시각(F-RNT-26 3단계).
 *
 * @param startTime 하루 한 번 대조를 시작하는 한국 시각({@code HH:mm}). 지자체마다 여기에 몇 분씩 더한다
 */
@ConfigurationProperties("moduta.rental.copy-reconcile")
public record CopyReconcileProperties(
        @DefaultValue("02:00") @DateTimeFormat(pattern = "HH:mm")
        LocalTime startTime) {}
