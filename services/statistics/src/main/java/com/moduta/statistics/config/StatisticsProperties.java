package com.moduta.statistics.config;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 통계 서비스 설정 값 묶음(D-STT-07, D-STT-17). */
@ConfigurationProperties(prefix = "moduta.statistics")
public record StatisticsProperties(
        @Nullable String anonKeySalt, int reflectedRentalRetentionDays, int uniqueUserRetentionMonths) {

    public static final int DEFAULT_REFLECTED_RENTAL_RETENTION_DAYS = 90;
    public static final int DEFAULT_UNIQUE_USER_RETENTION_MONTHS = 24;

    public StatisticsProperties {
        if (reflectedRentalRetentionDays <= 0) {
            reflectedRentalRetentionDays = DEFAULT_REFLECTED_RENTAL_RETENTION_DAYS;
        }
        if (uniqueUserRetentionMonths <= 0) {
            uniqueUserRetentionMonths = DEFAULT_UNIQUE_USER_RETENTION_MONTHS;
        }
    }
}
