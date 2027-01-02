package com.moduta.statistics.config;

import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 통계 서비스 설정 값 묶음(D-STT-07, D-STT-09, D-STT-10, D-STT-16, D-STT-17). */
@ConfigurationProperties(prefix = "moduta.statistics")
public record StatisticsProperties(
        @Nullable String anonKeySalt,
        int reflectedRentalRetentionDays,
        int uniqueUserRetentionMonths,
        int reconWindowDays,
        int reconHoldMinutes,
        int reconRunRetentionDays,
        int reconNoResponseDays,
        int rentalPageSize) {

    public static final int DEFAULT_REFLECTED_RENTAL_RETENTION_DAYS = 90;
    public static final int DEFAULT_UNIQUE_USER_RETENTION_MONTHS = 24;
    public static final int DEFAULT_RECON_WINDOW_DAYS = 14;
    public static final int DEFAULT_RECON_HOLD_MINUTES = 10;
    public static final int DEFAULT_RECON_RUN_RETENTION_DAYS = 365;
    public static final int DEFAULT_RECON_NO_RESPONSE_DAYS = 7;
    public static final int DEFAULT_RENTAL_PAGE_SIZE = 1000;

    public StatisticsProperties {
        if (reflectedRentalRetentionDays <= 0) {
            reflectedRentalRetentionDays = DEFAULT_REFLECTED_RENTAL_RETENTION_DAYS;
        }
        if (uniqueUserRetentionMonths <= 0) {
            uniqueUserRetentionMonths = DEFAULT_UNIQUE_USER_RETENTION_MONTHS;
        }
        if (reconWindowDays <= 0) {
            reconWindowDays = DEFAULT_RECON_WINDOW_DAYS;
        }
        if (reconHoldMinutes <= 0) {
            reconHoldMinutes = DEFAULT_RECON_HOLD_MINUTES;
        }
        if (reconRunRetentionDays <= 0) {
            reconRunRetentionDays = DEFAULT_RECON_RUN_RETENTION_DAYS;
        }
        if (reconNoResponseDays <= 0) {
            reconNoResponseDays = DEFAULT_RECON_NO_RESPONSE_DAYS;
        }
        if (rentalPageSize <= 0) {
            rentalPageSize = DEFAULT_RENTAL_PAGE_SIZE;
        }
    }
}
