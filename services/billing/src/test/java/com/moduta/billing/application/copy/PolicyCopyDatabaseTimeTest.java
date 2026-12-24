package com.moduta.billing.application.copy;

import static com.moduta.billing.BillingTestConfig.START;
import static com.moduta.billing.application.copy.PolicyVersions.version;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.moduta.billing.BillingTest;
import com.moduta.billing.application.copy.ApplyPolicyChange.Outcome;
import com.moduta.billing.application.port.PolicyPort;
import com.moduta.billing.domain.copy.PolicyChange;
import com.moduta.common.core.testing.MovableClock;
import com.moduta.common.persistence.DatabaseTime;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** pod의 시계만 어긋난 때. 시행 시각과 대조할 때는 DB 시각으로 판정한다(디렉터리 설계 4.7). */
@BillingTest
class PolicyCopyDatabaseTimeTest {

    private static final MovableClock DATABASE = MovableClock.at("2026-12-24T09:00:00");

    @TestConfiguration(proxyBeanMethods = false)
    static class SeparateTime {
        @Bean
        DatabaseTime databaseTime() {
            return DATABASE::instant;
        }
    }

    @Autowired
    ApplyPolicyChange applyPolicyChange;

    @Autowired
    ReconcilePolicyCopies reconcilePolicyCopies;

    @Autowired
    PolicyPort policyPort;

    @Autowired
    MovableClock podClock;

    @ParameterizedTest
    @ValueSource(strings = {"P2D", "P-2D"})
    @DisplayName("F-BIL-14 1·3단계 pod의 시계가 빠르거나 늦어도 현재 버전과 대조할 때를 DB 시각으로 판정한다")
    void judgesByDatabase(Duration podSkew) {
        podClock.moveTo(START.plus(podSkew).toZonedDateTime());

        assertThat(applyPolicyChange.execute(PolicyChange.deliver("001", version("V1", 1, START.plusSeconds(1), 1000))))
                .isEqualTo(Outcome.NO_CURRENT_VERSION);
        assertThat(applyPolicyChange.execute(PolicyChange.deliver("001", version("V2", 2, START, 1000))))
                .isEqualTo(Outcome.DONE);
        reconcilePolicyCopies.execute();
        reconcilePolicyCopies.execute();
        verify(policyPort, times(1)).listLastChangeNos();
    }
}
