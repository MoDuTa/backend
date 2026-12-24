package com.moduta.billing.application.pass;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.pass.MarkPassUsageTest.command;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.moduta.billing.BillingTest;
import com.moduta.billing.BillingTestConfig.BillingFixture;
import com.moduta.billing.domain.BillingErrorCode;
import com.moduta.common.core.error.BusinessException;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** pod의 시계만 어긋난 때. 이용권의 만료는 DB 시각으로 판정한다(디렉터리 설계 4.7). */
@BillingTest
class PassExpiryDatabaseTimeTest {

    private static final MovableClock DATABASE = MovableClock.at("2026-12-24T09:00:00");

    @TestConfiguration(proxyBeanMethods = false)
    static class SeparateTime {
        @Bean
        DatabaseTime databaseTime() {
            return DATABASE::instant;
        }
    }

    @Autowired
    CheckRentalEligibility checkRentalEligibility;

    @Autowired
    MarkPassUsage markPassUsage;

    @Autowired
    MovableClock podClock;

    @Autowired
    BillingFixture fixture;

    @ParameterizedTest
    @ValueSource(strings = {"PT2H", "PT-2H"})
    @DisplayName("F-BIL-10·11 pod의 시계가 빠르거나 늦어도 만료는 DB 시각으로 판정하고 표시 시각도 DB 시각으로 남긴다")
    void judgesExpiryByDatabase(Duration podSkew) {
        fixture.addPass("P1", "U1", "001", "ISSUED", START.plusHours(1), START.minusDays(1));

        moveTo(Duration.ofMinutes(59), podSkew);
        assertThat(checkRentalEligibility.execute("U1", "001").isEligible()).isTrue();
        assertThat(markPassUsage.execute(command("RQ1", "U1", "001", "P1")).getMarkedAt())
                .isEqualTo(START.plusMinutes(59));

        moveTo(Duration.ofMinutes(60), podSkew);
        assertThat(checkRentalEligibility.execute("U1", "001").getRejectReason())
                .isEqualTo("PASS_EXPIRED");
        assertThatExceptionOfType(BusinessException.class)
                .isThrownBy(() -> markPassUsage.execute(command("RQ2", "U1", "001", "P1")))
                .satisfies(e -> assertThat(e.getErrorCode()).isEqualTo(BillingErrorCode.BIL_PASS_EXPIRED));
    }

    private void moveTo(Duration elapsed, Duration podSkew) {
        DATABASE.moveTo(START.plus(elapsed).toZonedDateTime());
        podClock.moveTo(START.plus(elapsed).plus(podSkew).toZonedDateTime());
    }
}
